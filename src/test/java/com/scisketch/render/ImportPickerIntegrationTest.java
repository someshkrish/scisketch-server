package com.scisketch.render;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.controller.S3Controller;
import com.scisketch.render.controller.v1.ImportPickerController;
import com.scisketch.render.controller.v1.ImportPickerController.GraphItem;
import com.scisketch.render.controller.v1.ImportPickerController.IllustrationItem;
import com.scisketch.render.controller.v1.ImportPickerController.SlideItem;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.RenderAssetKind;
import com.scisketch.render.modal.RenderAssetStatus;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchRenderAsset;
import com.scisketch.render.repository.*;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.FileAccessService;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.RenditionRenderService;
import com.scisketch.render.service.RenditionService;
import com.scisketch.render.service.SketchFileRefService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Runs the picker endpoints, the slide-row sync and the file-access rules against a REAL
 * Postgres (Flyway V1..V12 applied, Hibernate validate), because most of what can go wrong
 * here is in the JPQL (sub-selects over the sharing tables, pagination, enum columns) and in
 * the way the pieces meet, which mocks cannot prove.
 *
 * Fixture: u1 owns an illustration (3 slides), a poster, and a graph sketch with two graphs that
 * have images and one that does not; u1 shares the illustration and the graph sketch with u2
 * (VIEW). u3 has nothing shared.
 */
@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class ImportPickerIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired JdbcTemplate jdbc;
    @PersistenceContext EntityManager em;
    @Autowired SketchRepository sketchRepository;
    @Autowired GraphRepository graphRepository;
    @Autowired SketchMetaRepository sketchMetaRepository;
    @Autowired SketchRenderAssetRepository renderAssetRepository;
    @Autowired SketchFileRefRepository fileRefRepository;
    @Autowired FileAssetRepository fileAssetRepository;
    @Autowired FolderRepository folderRepository;
    @Autowired FolderShareRepository folderShareRepository;
    @Autowired SketchShareRepository sketchShareRepository;
    @Autowired DatasetRepository datasetRepository;
    @Autowired SubDatasetRepository subDatasetRepository;
    @Autowired OrgMembershipRepository orgMembershipRepository;
    @Autowired OrganizationRepository organizationRepository;
    @Autowired UsersRepository usersRepository;
    @Autowired ResourceShareLinkRepository resourceShareLinkRepository;

    private AccessControlService accessControl;
    private ImportPickerController controller;
    private FileAccessService fileAccess;
    private RenditionService renditionService;
    private FileService fileService;

    @BeforeEach
    void setUp() {
        CurrentOrgResolver orgResolver = mock(CurrentOrgResolver.class);
        when(orgResolver.resolve(any())).thenReturn("org1");
        accessControl = new AccessControlService(folderRepository, sketchRepository, folderShareRepository,
                sketchShareRepository, orgMembershipRepository, organizationRepository, usersRepository,
                orgResolver, resourceShareLinkRepository);
        fileService = mock(FileService.class);
        renditionService = new RenditionService(renderAssetRepository, fileService, com.scisketch.render.service.SketchContentTestSupport.plain());
        controller = new ImportPickerController(sketchRepository, graphRepository, sketchMetaRepository,
                renderAssetRepository, accessControl, orgResolver, renditionService, mock(RenditionRenderService.class));
        fileAccess = new FileAccessService(fileAssetRepository, fileRefRepository, renderAssetRepository,
                sketchRepository, graphRepository, datasetRepository, subDatasetRepository, accessControl);

        user("u1", "owner@x.io", "Owner");
        user("u2", "viewer@x.io", "Viewer");
        user("u3", "stranger@x.io", "Stranger");
        jdbc.update("INSERT INTO organizations (id, name, created_at) VALUES ('org1', 'Lab', now())");

        file("f-ill", "u1", "SKETCH");
        file("f-thumb", "u1", "SKETCH");
        sketch("ill1", "Cell signalling", 1, "u1", "f-ill", "f-thumb");
        sketch("poster1", "My poster", 3, "u1", null, null);
        sketch("gsk1", "Assay sketch", 4, "u1", null, null);
        for (int i = 0; i < 3; i++) {
            jdbc.update("INSERT INTO sketch_meta (meta_id, sketch_id, slide_id, slide_name) VALUES (?,?,?,?)",
                    "m" + i, "ill1", "slide-" + i, "Slide " + (i + 1));
        }
        share("ill1", "u2", "VIEW", null);
        share("gsk1", "u2", "VIEW", null);

        file("f-ds", "u1", "DATASET");
        jdbc.update("INSERT INTO datasets (id, name, file_id, project_id, owner_user_id, org_id, created_at, updated_at) "
                + "VALUES ('d1','Assay A','f-ds','gsk1','u1','org1',now(),now())");
        file("f-g1", "u1", "GRAPH");
        file("f-g2", "u1", "GRAPH");
        graph("g1", "Dose response", "bar", "f-g1");
        graph("g2", "Growth curve", "line", "f-g2");
        graph("g3", "No image yet", "bar", null);
    }

    // ---- fixtures ----------------------------------------------------------------------

    private void user(String id, String email, String name) {
        jdbc.update("INSERT INTO users (id, email, display_name, created_at, updated_at) VALUES (?,?,?,now(),now())", id, email, name);
    }

    private void file(String id, String owner, String category) {
        jdbc.update("INSERT INTO files (id, user_id, category, bucket, path, size_mb, is_public, created_at, updated_at) "
                + "VALUES (?,?,?,'b',?,1,false,now(),now())", id, owner, category, "k/" + id);
    }

    private void sketch(String id, String name, int type, String owner, String fileId, String thumbId) {
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, org_id, file_id, thumbnail_file_id, created_at, updated_at) "
                + "VALUES (?,?,?,?, 'org1', ?, ?, now(), now())", id, name, type, owner, fileId, thumbId);
    }

    private void share(String sketchId, String toUser, String permission, String revokedAt) {
        jdbc.update("INSERT INTO sketch_shares (id, sketch_id, shared_with_user_id, permission, shared_by_user_id, created_at, revoked_at) "
                        + "VALUES (?,?,?,?,'u1', now(), " + (revokedAt == null ? "NULL" : "now()") + ")",
                "sh-" + sketchId + "-" + toUser + (revokedAt == null ? "" : "-r"), sketchId, toUser, permission);
    }

    private void graph(String id, String name, String type, String imageFileId) {
        jdbc.update("INSERT INTO graphs (id, name, type, dataset_id, image_file_id, org_id, created_at, updated_at) "
                + "VALUES (?,?,?, 'd1', ?, 'org1', now(), now())", id, name, type, imageFileId);
    }

    // ---- illustrations -----------------------------------------------------------------

    @Test
    void mineListsOnlyMyIllustrationsWithSlideCountAndNotPostersOrGraphSketches() {
        Page<IllustrationItem> page = controller.listIllustrations("u1", "mine", null, 0, 12, "updatedAt", "desc");
        assertThat(page.getContent()).extracting(IllustrationItem::id).containsExactly("ill1");
        IllustrationItem item = page.getContent().get(0);
        assertEquals(3, item.slideCount());
        assertEquals("EDIT", item.permission());
        assertEquals("/api/s3/download/f-thumb", item.thumbnailUrl());
        assertThat(item.owner()).isNull();
    }

    @Test
    void sharedListsIllustrationSharedWithMeWithOwnerAndPermission() {
        Page<IllustrationItem> page = controller.listIllustrations("u2", "shared", null, 0, 12, "updatedAt", "desc");
        assertThat(page.getContent()).extracting(IllustrationItem::id).containsExactly("ill1");
        assertEquals("VIEW", page.getContent().get(0).permission());
        assertEquals("owner@x.io", page.getContent().get(0).owner().email());
    }

    @Test
    void sharedIsEmptyForSomeoneNothingIsSharedWith() {
        assertThat(controller.listIllustrations("u3", "shared", null, 0, 12, "updatedAt", "desc").getTotalElements()).isZero();
    }

    @Test
    void ownersOwnIllustrationsNeverAppearInTheirSharedTab() {
        assertThat(controller.listIllustrations("u1", "shared", null, 0, 12, "updatedAt", "desc").getTotalElements()).isZero();
    }

    @Test
    void revokedShareDisappearsFromSharedTab() {
        jdbc.update("UPDATE sketch_shares SET revoked_at = now() WHERE sketch_id = 'ill1'");
        assertThat(controller.listIllustrations("u2", "shared", null, 0, 12, "updatedAt", "desc").getTotalElements()).isZero();
    }

    @Test
    void illustrationSearchMatchesNameCaseInsensitively() {
        assertThat(controller.listIllustrations("u1", "mine", "CELL", 0, 12, "updatedAt", "desc").getContent()).hasSize(1);
        assertThat(controller.listIllustrations("u1", "mine", "nothing-like-this", 0, 12, "updatedAt", "desc").getContent()).isEmpty();
    }

    @Test
    void illustrationListIsPaginatedAndSizeIsClamped() {
        for (int i = 0; i < 14; i++) {
            sketch("extra" + i, "Extra " + i, 1, "u1", null, null);
        }
        Page<IllustrationItem> first = controller.listIllustrations("u1", "mine", null, 0, 12, "name", "asc");
        assertEquals(15, first.getTotalElements());
        assertEquals(2, first.getTotalPages());
        assertEquals(12, first.getContent().size());
        assertEquals(3, controller.listIllustrations("u1", "mine", null, 1, 12, "name", "asc").getContent().size());
        // size above the maximum is clamped to 50, size below 1 falls back to the default
        assertEquals(50, controller.listIllustrations("u1", "mine", null, 0, 1000, "name", "asc").getSize());
        assertEquals(12, controller.listIllustrations("u1", "mine", null, 0, 0, "name", "asc").getSize());
    }

    @Test
    void invalidScopeIsABadRequest() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.listIllustrations("u1", "everything", null, 0, 12, "updatedAt", "desc"));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    // ---- slides ------------------------------------------------------------------------

    private void slideRows() {
        for (int i = 0; i < 3; i++) {
            jdbc.update("INSERT INTO sketch_render_assets (id, sketch_id, kind, item_id, item_name, position, status, created_at, updated_at) "
                    + "VALUES (?,?,'SLIDE',?,?,?, 'PENDING', now(), now())", "ra" + i, "ill1", "slide-" + i, "Slide " + (i + 1), i);
        }
    }

    @Test
    void slidesArePagedInSlideOrderForAViewer() {
        slideRows();
        Page<SlideItem> first = controller.listSlides("u2", "ill1", 0, 2);
        assertEquals(3, first.getTotalElements());
        assertThat(first.getContent()).extracting(SlideItem::slideId).containsExactly("slide-0", "slide-1");
        Page<SlideItem> second = controller.listSlides("u2", "ill1", 1, 2);
        assertThat(second.getContent()).extracting(SlideItem::slideId).containsExactly("slide-2");
        assertThat(first.getContent().get(0).imageUrl()).isNull(); // not rendered yet
        assertEquals("PENDING", first.getContent().get(0).status());
    }

    @Test
    void slidesAreForbiddenWithoutViewAccess() {
        slideRows();
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> controller.listSlides("u3", "ill1", 0, 6));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void slidesOfAPosterAreABadRequest() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> controller.listSlides("u1", "poster1", 0, 6));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void slidesOfAnUnknownSketchAre404() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> controller.listSlides("u1", "nope", 0, 6));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    // ---- graphs ------------------------------------------------------------------------

    @Test
    void mineListsMyGraphsThatHaveAnImageAndSkipsOnesWithout() {
        Page<GraphItem> page = controller.listGraphs("u1", "mine", null, null, 0, 12, "name", "asc");
        assertThat(page.getContent()).extracting(GraphItem::id).containsExactly("g1", "g2");
        GraphItem g = page.getContent().get(0);
        assertEquals("/api/s3/download/f-g1", g.imageUrl());
        assertEquals("Assay sketch", g.sketchName());
        assertEquals("Assay A", g.datasetName());
        assertEquals("EDIT", g.permission());
    }

    @Test
    void sharedListsGraphsOfSketchesSharedWithMeWithPermissionAndOwner() {
        Page<GraphItem> page = controller.listGraphs("u2", "shared", null, null, 0, 12, "name", "asc");
        assertThat(page.getContent()).extracting(GraphItem::id).containsExactly("g1", "g2");
        assertEquals("VIEW", page.getContent().get(0).permission());
        assertEquals("Owner", page.getContent().get(0).owner().name());
    }

    @Test
    void graphsOfAnUnsharedSketchAreInvisibleToAStranger() {
        assertThat(controller.listGraphs("u3", "shared", null, null, 0, 12, "name", "asc").getTotalElements()).isZero();
        assertThat(controller.listGraphs("u3", "mine", null, null, 0, 12, "name", "asc").getTotalElements()).isZero();
    }

    @Test
    void revokedShareHidesTheGraphs() {
        jdbc.update("UPDATE sketch_shares SET revoked_at = now() WHERE sketch_id = 'gsk1'");
        assertThat(controller.listGraphs("u2", "shared", null, null, 0, 12, "name", "asc").getTotalElements()).isZero();
    }

    @Test
    void graphSearchAndDatasetFilterNarrowTheResults() {
        assertThat(controller.listGraphs("u1", "mine", "growth", null, 0, 12, "name", "asc").getContent())
                .extracting(GraphItem::id).containsExactly("g2");
        assertThat(controller.listGraphs("u1", "mine", "line", null, 0, 12, "name", "asc").getContent())
                .extracting(GraphItem::id).containsExactly("g2"); // matches graph type
        assertThat(controller.listGraphs("u1", "mine", null, "d1", 0, 12, "name", "asc").getTotalElements()).isEqualTo(2);
        assertThat(controller.listGraphs("u1", "mine", null, "other-dataset", 0, 12, "name", "asc").getTotalElements()).isZero();
        assertThat(controller.listGraphs("u1", "mine", null, "all", 0, 12, "name", "asc").getTotalElements()).isEqualTo(2);
    }

    @Test
    void graphListIsPaginated() {
        for (int i = 0; i < 13; i++) {
            file("f-more" + i, "u1", "GRAPH");
            graph("gm" + i, "More " + i, "bar", "f-more" + i);
        }
        Page<GraphItem> p0 = controller.listGraphs("u1", "mine", null, null, 0, 12, "name", "asc");
        assertEquals(15, p0.getTotalElements());
        assertEquals(12, p0.getContent().size());
        assertEquals(3, controller.listGraphs("u1", "mine", null, null, 1, 12, "name", "asc").getContent().size());
    }

    // ---- who can load which file (FileAccessService against the real tables) -----------

    @Test
    void viewerCanLoadAThumbnailAndAGraphImageOfSharedSketchesButAStrangerCannot() {
        assertThat(canRead("f-thumb", "u2")).isTrue();
        assertThat(canRead("f-g1", "u2")).isTrue();
        assertThat(canRead("f-thumb", "u3")).isFalse();
        assertThat(canRead("f-g1", "u3")).isFalse();
        assertThat(canRead("f-g1", "u1")).isTrue(); // owner
    }

    @Test
    void revokingTheShareStopsFileAccessImmediately() {
        assertThat(canRead("f-g1", "u2")).isTrue();
        jdbc.update("UPDATE sketch_shares SET revoked_at = now() WHERE sketch_id = 'gsk1'");
        assertThat(canRead("f-g1", "u2")).isFalse();
    }

    @Test
    void sceneGraphReferencedUploadFollowsTheSketchSharing() {
        file("f-up", "u1", "UPLOAD");
        jdbc.update("INSERT INTO sketch_file_refs (sketch_id, file_id, created_at) VALUES ('ill1','f-up', now())");
        assertThat(canRead("f-up", "u2")).isTrue();
        assertThat(canRead("f-up", "u3")).isFalse();
        // a file referenced by a sketch nobody shared with u2 stays unreadable
        file("f-up2", "u1", "UPLOAD");
        jdbc.update("INSERT INTO sketch_file_refs (sketch_id, file_id, created_at) VALUES ('poster1','f-up2', now())");
        assertThat(canRead("f-up2", "u2")).isFalse();
    }

    @Test
    void previewRenditionFollowsItsSketch() {
        file("f-low", "u1", "RENDITION");
        jdbc.update("INSERT INTO sketch_render_assets (id, sketch_id, kind, item_id, item_name, position, low_file_id, status, created_at, updated_at) "
                + "VALUES ('ra-low','ill1','SLIDE','slide-0','Slide 1',0,'f-low','READY', now(), now())");
        assertThat(canRead("f-low", "u2")).isTrue();
        assertThat(canRead("f-low", "u3")).isFalse();
    }

    @Test
    void deletingTheFileCascadesItsReferences() {
        file("f-up", "u1", "UPLOAD");
        jdbc.update("INSERT INTO sketch_file_refs (sketch_id, file_id, created_at) VALUES ('ill1','f-up', now())");
        jdbc.update("DELETE FROM files WHERE id = 'f-up'");
        assertEquals(0, fileRefRepository.countByFileId("f-up"));
    }

    @Test
    void deletingTheSketchCascadesReferencesAndRenderAssets() {
        slideRows();
        file("f-up", "u1", "UPLOAD");
        jdbc.update("INSERT INTO sketch_file_refs (sketch_id, file_id, created_at) VALUES ('poster1','f-up', now())");
        jdbc.update("DELETE FROM sketch_shares WHERE sketch_id = 'ill1'");
        jdbc.update("DELETE FROM sketch_meta WHERE sketch_id = 'ill1'");
        jdbc.update("DELETE FROM sketches WHERE id IN ('ill1','poster1')");
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM sketch_render_assets", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM sketch_file_refs", Integer.class));
    }

    private boolean canRead(String fileId, String userId) {
        FileAsset f = fileAssetRepository.findById(fileId).orElseThrow();
        return fileAccess.canRead(f, userId);
    }

    // ---- slide row sync against the real table -----------------------------------------

    private Map<String, Object> scene(Object... slideIdAndTitleAndBody) {
        List<Object> layers = new ArrayList<>();
        for (int i = 0; i < slideIdAndTitleAndBody.length; i += 3) {
            layers.add(Map.of("id", slideIdAndTitleAndBody[i], "title", slideIdAndTitleAndBody[i + 1],
                    "nodes", List.of(Map.of("text", slideIdAndTitleAndBody[i + 2]))));
        }
        return Map.of("layers", layers);
    }

    private Sketch ill1() {
        return sketchRepository.findById("ill1").orElseThrow();
    }

    @Test
    void firstSyncCreatesPendingRowsInOrderWithNames() {
        RenditionService.SlideSyncResult r = renditionService.syncSlides(ill1(), scene("a", "Intro", "x", "b", "", "y"));
        assertEquals(2, r.created());
        assertThat(r.pendingSlideIds()).containsExactly("a", "b");
        List<SketchRenderAsset> rows = renderAssetRepository.findBySketch_IdAndKind("ill1", RenderAssetKind.SLIDE);
        assertThat(rows).extracting(SketchRenderAsset::getItemName).containsExactlyInAnyOrder("Intro", "Slide 2");
        assertThat(rows).allSatisfy(row -> {
            assertEquals(RenderAssetStatus.PENDING, row.getStatus());
            assertEquals(64, row.getContentHash().length());
        });
    }

    @Test
    void unchangedSaveChangesNothingAndOnlyTheEditedSlideBecomesPending() {
        renditionService.syncSlides(ill1(), scene("a", "Intro", "x", "b", "Two", "y"));
        markAllReady();

        RenditionService.SlideSyncResult same = renditionService.syncSlides(ill1(), scene("a", "Intro", "x", "b", "Two", "y"));
        assertEquals(0, same.created() + same.updated() + same.removed());
        assertEquals(2, same.unchanged());
        assertThat(same.pendingSlideIds()).isEmpty();

        RenditionService.SlideSyncResult edited = renditionService.syncSlides(ill1(), scene("a", "Intro", "x", "b", "Two", "CHANGED"));
        assertEquals(1, edited.updated());
        assertThat(edited.pendingSlideIds()).containsExactly("b");
    }

    @Test
    void selectingAnotherSlideDoesNotMarkAnyPreviewPending() {
        // `active` (which slide is selected) flips on every click and differs between two open editors;
        // it is not part of what the slide looks like.
        Map<String, Object> first = Map.of("layers", List.of(
                Map.of("id", "a", "title", "A", "active", true, "nodes", List.of()),
                Map.of("id", "b", "title", "B", "active", false, "nodes", List.of())));
        renditionService.syncSlides(ill1(), first);
        markAllReady();
        Map<String, Object> second = Map.of("layers", List.of(
                Map.of("id", "a", "title", "A", "active", false, "nodes", List.of()),
                Map.of("id", "b", "title", "B", "active", true, "nodes", List.of())));
        RenditionService.SlideSyncResult r = renditionService.syncSlides(ill1(), second);
        assertEquals(0, r.updated());
        assertThat(r.pendingSlideIds()).isEmpty();
    }

    @Test
    void reorderingSlidesUpdatesPositionWithoutMarkingThemPending() {
        renditionService.syncSlides(ill1(), scene("a", "A", "x", "b", "B", "y"));
        markAllReady();
        RenditionService.SlideSyncResult r = renditionService.syncSlides(ill1(), scene("b", "B", "y", "a", "A", "x"));
        assertEquals(2, r.updated());
        assertThat(r.pendingSlideIds()).isEmpty();
        List<SketchRenderAsset> ordered = renderAssetRepository
                .findBySketch_IdAndKindOrderByPositionAsc("ill1", RenderAssetKind.SLIDE, org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(ordered).extracting(SketchRenderAsset::getItemId).containsExactly("b", "a");
    }

    @Test
    void removedSlideLosesItsRowAndItsPreviewFile() {
        renditionService.syncSlides(ill1(), scene("a", "A", "x", "b", "B", "y"));
        file("f-prev", "u1", "RENDITION");
        em.flush();
        jdbc.update("UPDATE sketch_render_assets SET low_file_id = 'f-prev', status = 'READY' WHERE item_id = 'b'");
        evict();

        RenditionService.SlideSyncResult r = renditionService.syncSlides(ill1(), scene("a", "A", "x"));
        assertEquals(1, r.removed());
        assertThat(renderAssetRepository.findBySketch_IdAndKind("ill1", RenderAssetKind.SLIDE))
                .extracting(SketchRenderAsset::getItemId).containsExactly("a");
        verify(fileService).delete("f-prev");
    }

    @Test
    void aFailedOrUnfinishedSlideIsRetriedOnTheNextSaveEvenIfUnchanged() {
        renditionService.syncSlides(ill1(), scene("a", "A", "x"));
        em.flush();
        jdbc.update("UPDATE sketch_render_assets SET status = 'FAILED', error = 'boom'");
        evict();
        RenditionService.SlideSyncResult r = renditionService.syncSlides(ill1(), scene("a", "A", "x"));
        assertThat(r.pendingSlideIds()).containsExactly("a");
    }

    @Test
    void sceneGraphWithoutLayersIsIgnored() {
        RenditionService.SlideSyncResult r = renditionService.syncSlides(ill1(), Map.of("nodes", List.of()));
        assertEquals(0, r.created());
        verify(fileService, never()).delete(any());
    }

    @Test
    void duplicateSlideIdsKeepTheFirst() {
        RenditionService.SlideSyncResult r = renditionService.syncSlides(ill1(), scene("a", "First", "x", "a", "Second", "y"));
        assertEquals(1, r.created());
        assertThat(renderAssetRepository.findBySketch_IdAndKind("ill1", RenderAssetKind.SLIDE))
                .extracting(SketchRenderAsset::getItemName).containsExactly("First");
    }

    @Test
    void ensureSlideRowsBuildsRowsForAnIllustrationSavedBeforeTheFeature() throws Exception {
        String json = "{\"layers\":[{\"id\":\"s1\",\"title\":\"One\"},{\"id\":\"s2\"}]}";
        when(fileService.download("f-ill")).thenReturn(new java.io.ByteArrayInputStream(json.getBytes()));
        renditionService.ensureSlideRows(ill1());
        assertEquals(2, renderAssetRepository.countBySketch_IdAndKind("ill1", RenderAssetKind.SLIDE));
        // idempotent: a second call finds rows and does not read the scene graph again
        renditionService.ensureSlideRows(ill1());
        verify(fileService, org.mockito.Mockito.times(1)).download(eq("f-ill"));
    }

    /** JdbcTemplate writes bypass Hibernate's first-level cache; evict it so the service re-reads the rows. */
    private void evict() {
        em.flush();
        em.clear();
    }

    private void markAllReady() {
        em.flush();
        jdbc.update("UPDATE sketch_render_assets SET status = 'READY'");
        evict();
    }

    // ---- uploads pagination ------------------------------------------------------------

    private void uploads(int n) {
        for (int i = 0; i < n; i++) {
            jdbc.update("INSERT INTO files (id, user_id, category, bucket, path, size_mb, content_type, is_public, created_at, updated_at) "
                    + "VALUES (?, 'u1', 'UPLOAD', 'b', ?, 1, 'image/png', false, now() - (? * interval '1 minute'), now())",
                    "up" + i, "uploads/u1/" + java.util.UUID.randomUUID() + "_" + (i == 3 ? "Western-Blot" : "pic" + i) + ".png", i);
        }
    }

    private S3Controller s3() {
        return new S3Controller(fileService, fileAccess, usersRepository, fileAssetRepository, "b");
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadsArePagedNewestFirstWhenAPageIsRequested() {
        uploads(14);
        Page<Map<String, Object>> p0 = (Page<Map<String, Object>>) s3().listUploads("u1", 0, 12, null).getBody();
        assertEquals(14, p0.getTotalElements());
        assertEquals(2, p0.getTotalPages());
        assertEquals(12, p0.getContent().size());
        assertEquals("up0", p0.getContent().get(0).get("fileId")); // newest first
        Page<Map<String, Object>> p1 = (Page<Map<String, Object>>) s3().listUploads("u1", 1, 12, null).getBody();
        assertEquals(2, p1.getContent().size());
        assertEquals(50, ((Page<?>) s3().listUploads("u1", 0, 999, null).getBody()).getSize());
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadSearchMatchesTheFileNameCaseInsensitively() {
        uploads(5);
        Page<Map<String, Object>> hit = (Page<Map<String, Object>>) s3().listUploads("u1", 0, 12, "WESTERN").getBody();
        assertEquals(1, hit.getTotalElements());
        assertEquals("Western-Blot.png", hit.getContent().get(0).get("name"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadListingOnlyEverContainsTheCallersOwnFiles() {
        uploads(3);
        Page<Map<String, Object>> other = (Page<Map<String, Object>>) s3().listUploads("u2", 0, 12, null).getBody();
        assertEquals(0, other.getTotalElements());
    }

    @Test
    @SuppressWarnings("unchecked")
    void withoutAPageParameterTheLegacyArrayShapeIsKept() {
        uploads(3);
        Object body = s3().listUploads("u1", null, 12, null).getBody();
        assertThat(body).isInstanceOf(List.class);
        assertEquals(3, ((List<Map<String, Object>>) body).size());
    }

    @Test
    void datasetAndSubDatasetFilesFollowTheSketchSharing() {
        file("f-sub", "u1", "DATASET");
        jdbc.update("INSERT INTO sub_datasets (id, dataset_id, org_id, name, file_id, is_internal, created_at, updated_at) "
                + "VALUES ('sd1','d1','org1','SubData 1','f-sub', true, now(), now())");
        assertThat(canRead("f-ds", "u2")).isTrue();   // the dataset's data file, dataset is in shared sketch gsk1
        assertThat(canRead("f-sub", "u2")).isTrue();  // a graph's filtered rows
        assertThat(canRead("f-ds", "u3")).isFalse();
        assertThat(canRead("f-sub", "u3")).isFalse();
    }

    @Test
    void illustrationCardUsesTheFirstSlidePreviewWhenThereIsOneElseTheSketchThumbnail() {
        // no preview yet: the sketch thumbnail
        assertEquals("/api/s3/download/f-thumb",
                controller.listIllustrations("u1", "mine", null, 0, 12, "updatedAt", "desc").getContent().get(0).thumbnailUrl());
        // a preview of the FIRST slide exists: it wins (the thumbnail is made by the older job and drops uploaded images)
        file("f-prev0", "u1", "RENDITION");
        file("f-prev1", "u1", "RENDITION");
        jdbc.update("INSERT INTO sketch_render_assets (id, sketch_id, kind, item_id, item_name, position, low_file_id, status, created_at, updated_at) "
                + "VALUES ('ra-0','ill1','SLIDE','slide-0','Slide 1',0,'f-prev0','READY', now(), now()), "
                + "('ra-1','ill1','SLIDE','slide-1','Slide 2',1,'f-prev1','READY', now(), now())");
        assertEquals("/api/s3/download/f-prev0",
                controller.listIllustrations("u1", "mine", null, 0, 12, "updatedAt", "desc").getContent().get(0).thumbnailUrl());
        assertEquals("/api/s3/download/f-prev0",
                controller.listIllustrations("u2", "shared", null, 0, 12, "updatedAt", "desc").getContent().get(0).thumbnailUrl());
    }
}
