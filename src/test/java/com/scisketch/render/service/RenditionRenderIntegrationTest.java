package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.RenderAssetKind;
import com.scisketch.render.modal.RenderAssetStatus;
import com.scisketch.render.modal.SketchRenderAsset;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.SketchRenderAssetRepository;
import com.scisketch.render.repository.SketchRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RenditionRenderService against a real Postgres: which slides get rendered, what is stored, the
 * hash race (a slide edited while its preview renders stays PENDING), failure handling, replacement
 * of an old preview, the per-pass cap, and coalescing of repeated requests. S3 and the platform are
 * replaced; the file rows and slide rows are real so the foreign keys are exercised.
 */
@DataJpaTest
@Testcontainers
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class RenditionRenderIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired JdbcTemplate jdbc;
    @PersistenceContext EntityManager em;
    @Autowired SketchRepository sketchRepository;
    @Autowired SketchRenderAssetRepository assetRepository;
    @Autowired FileAssetRepository fileAssetRepository;
    @Autowired PlatformTransactionManager txManager;

    private FileService fileService;
    private PlatformRenderClient platform;
    private SceneGraphImageInliner inliner;
    private RenditionRenderService service;
    private RenditionService renditionService;

    @BeforeEach
    void setUp() throws Exception {
        fileService = mock(FileService.class);
        platform = mock(PlatformRenderClient.class);
        inliner = mock(SceneGraphImageInliner.class);
        // upload really inserts a files row (the slide row has a foreign key to it)
        when(fileService.upload(anyString(), anyString(), any(byte[].class), anyString(), any(Users.class), any(FileCategory.class)))
                .thenAnswer(inv -> {
                    FileAsset f = new FileAsset();
                    f.setBucket(inv.getArgument(0));
                    f.setPath(inv.getArgument(1));
                    byte[] data = inv.getArgument(2);
                    f.setSizeMb(data.length / 1048576.0);
                    f.setContentType(inv.getArgument(3));
                    f.setUser(inv.getArgument(4));
                    f.setCategory(inv.getArgument(5));
                    return fileAssetRepository.saveAndFlush(f);
                });
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenReturn(png(480, 336));
        service = new RenditionRenderService(sketchRepository, assetRepository, fileService, SketchContentTestSupport.plain(), inliner, platform, txManager, "bucket", Runnable::run);
        renditionService = new RenditionService(assetRepository, fileService, SketchContentTestSupport.plain());

        jdbc.update("INSERT INTO users (id, email, display_name, created_at, updated_at) VALUES ('owner','o@x.io','Owner',now(),now())");
        jdbc.update("INSERT INTO files (id, user_id, category, bucket, path, size_mb, is_public, created_at, updated_at) "
                + "VALUES ('scene','owner','SKETCH','b','scene.json',0.1,false,now(),now())");
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, file_id, created_at, updated_at) VALUES ('ill','Illustration',1,'owner','scene',now(),now())");
    }

    private static byte[] png(int w, int h) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private String sceneJson(int slides, int width, int height) {
        StringBuilder sb = new StringBuilder("{\"version\":\"2.0\",\"layers\":[");
        for (int i = 0; i < slides; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"s").append(i).append("\",\"title\":\"Slide ").append(i + 1).append("\",\"width\":").append(width)
                    .append(",\"height\":").append(height).append(",\"nodes\":[]}");
        }
        return sb.append("]}").toString();
    }

    private void scene(String json) throws Exception {
        when(fileService.download("scene")).thenAnswer(inv -> new ByteArrayInputStream(json.getBytes()));
    }

    /** The slide rows, created by the real sync from the same scene graph. */
    @SuppressWarnings("unchecked")
    private void syncRows(String json) throws Exception {
        Map<String, Object> parsed = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
        renditionService.syncSlides(sketchRepository.findById("ill").orElseThrow(), parsed);
        em.flush();
        em.clear();
    }

    private List<SketchRenderAsset> rows() {
        em.flush();
        em.clear();
        return assetRepository.findBySketch_IdAndKind("ill", RenderAssetKind.SLIDE);
    }

    private SketchRenderAsset row(String slideId) {
        return rows().stream().filter(r -> r.getItemId().equals(slideId)).findFirst().orElseThrow();
    }

    @Test
    void rendersPendingSlidesAtLowResolutionAndStoresThemAsSystemStorage() throws Exception {
        String json = sceneJson(2, 960, 672);
        scene(json);
        syncRows(json);

        service.renderPending("ill");

        // a 960 px wide slide: longer side 480 px = 0.5x = platform dpi 48; one layer sent per render
        verify(platform, times(2)).renderSlide(any(), anyString(), eq(48.0));
        for (SketchRenderAsset r : rows()) {
            assertEquals(RenderAssetStatus.READY, r.getStatus());
            assertEquals(480, r.getLowWidth());
            assertEquals(336, r.getLowHeight());
            assertThat(r.getLowFile()).isNotNull();
            assertEquals(FileCategory.RENDITION, r.getLowFile().getCategory());
            assertEquals("owner", r.getLowFile().getUser().getId());
            assertThat(r.getLowFile().getPath()).startsWith("renditions/ill/" + r.getItemId() + "_");
            assertThat(r.getError()).isNull();
        }
        verify(inliner, times(2)).inline(any(), eq("owner"));
    }

    @Test
    void theDpiFollowsTheSlideSoTheLongerSideIsAlways480() throws Exception {
        String json = sceneJson(1, 1920, 1080);
        scene(json);
        syncRows(json);
        service.renderPending("ill");
        verify(platform).renderSlide(any(), eq("s0"), eq(24.0));      // 1920 px: 0.25x

        jdbc.update("DELETE FROM sketch_render_assets");
        em.clear();
        String tall = sceneJson(1, 600, 1200);
        scene(tall);
        syncRows(tall);
        service.renderPending("ill");
        verify(platform).renderSlide(any(), eq("s0"), eq(38.4));      // 1200 px tall: 480/1200 = 0.4x
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlyOneLayerIsSentToTheRenderer() throws Exception {
        String json = sceneJson(3, 960, 672);
        scene(json);
        syncRows(json);
        service.renderPending("ill");
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(platform, times(3)).renderSlide(sent.capture(), anyString(), anyDouble());
        for (Map<String, Object> g : sent.getAllValues()) {
            assertEquals(1, ((List<?>) g.get("layers")).size());
        }
    }

    @Test
    void slidesThatAreAlreadyReadyAreNotRenderedAgain() throws Exception {
        String json = sceneJson(2, 960, 672);
        scene(json);
        syncRows(json);
        service.renderPending("ill");
        service.renderPending("ill");
        verify(platform, times(2)).renderSlide(any(), anyString(), anyDouble());   // 2 slides, once each
    }

    @Test
    void aSlideEditedWhileItsPreviewRendersStaysPendingForTheNextPass() throws Exception {
        String json = sceneJson(1, 960, 672);
        scene(json);
        syncRows(json);
        // the slide changes (new hash) at the moment the platform is rendering the old content
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenAnswer(inv -> {
            jdbc.update("UPDATE sketch_render_assets SET content_hash = 'eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee'");
            em.clear();
            return png(480, 336);
        });
        service.renderPending("ill");
        SketchRenderAsset r = row("s0");
        assertEquals(RenderAssetStatus.PENDING, r.getStatus());   // not marked ready against the wrong content
        assertThat(r.getLowFile()).isNotNull();                    // but the image is kept, better than nothing
    }

    @Test
    void aFailedRenderIsRecordedAndDoesNotStopTheOtherSlides() throws Exception {
        String json = sceneJson(3, 960, 672);
        scene(json);
        syncRows(json);
        when(platform.renderSlide(any(), eq("s1"), anyDouble())).thenThrow(new IllegalStateException("chromium crashed"));
        service.renderPending("ill");
        assertEquals(RenderAssetStatus.READY, row("s0").getStatus());
        assertEquals(RenderAssetStatus.READY, row("s2").getStatus());
        SketchRenderAsset failed = row("s1");
        assertEquals(RenderAssetStatus.FAILED, failed.getStatus());
        assertThat(failed.getError()).contains("chromium crashed");
        assertThat(failed.getLowFile()).isNull();
    }

    @Test
    void aFailedSlideIsRetriedOnTheNextPass() throws Exception {
        String json = sceneJson(1, 960, 672);
        scene(json);
        syncRows(json);
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenThrow(new IllegalStateException("boom")).thenReturn(png(480, 336));
        service.renderPending("ill");
        assertEquals(RenderAssetStatus.FAILED, row("s0").getStatus());
        service.renderPending("ill");
        assertEquals(RenderAssetStatus.READY, row("s0").getStatus());
        assertThat(row("s0").getError()).isNull();
    }

    @Test
    void anOldPreviewIsReplacedByANewFileAndDeleted() throws Exception {
        String json = sceneJson(1, 960, 672);
        scene(json);
        syncRows(json);
        service.renderPending("ill");
        String firstFileId = row("s0").getLowFile().getId();

        // the slide changes: sync marks it pending with a new hash, the next pass re-renders it
        String edited = json.replace("\"nodes\":[]", "\"nodes\":[{\"id\":\"n\"}]");
        scene(edited);
        syncRows(edited);
        service.renderPending("ill");

        SketchRenderAsset r = row("s0");
        assertEquals(RenderAssetStatus.READY, r.getStatus());
        assertThat(r.getLowFile().getId()).isNotEqualTo(firstFileId);   // immutable previews: a new file per content
        verify(fileService).delete(firstFileId);
    }

    @Test
    void aSlideMissingFromTheSavedSceneGraphIsLeftAlone() throws Exception {
        syncRows(sceneJson(2, 960, 672));
        scene(sceneJson(1, 960, 672));            // slide s1 vanished from the stored scene graph before the pass ran
        service.renderPending("ill");
        verify(platform, times(1)).renderSlide(any(), eq("s0"), anyDouble());
        assertEquals(RenderAssetStatus.PENDING, row("s1").getStatus());
    }

    @Test
    void nothingHappensForASketchWithNoSavedSceneGraphOrNoPendingSlides() throws Exception {
        service.renderPending("does-not-exist");
        jdbc.update("UPDATE sketches SET file_id = NULL WHERE id = 'ill'");
        em.clear();
        service.renderPending("ill");
        verify(platform, never()).renderSlide(any(), anyString(), anyDouble());
        verify(fileService, never()).download(anyString());
    }

    @Test
    void aVeryLargeDeckIsRenderedInCappedPasses() throws Exception {
        int slides = RenditionRenderService.MAX_SLIDES_PER_PASS + 5;
        String json = sceneJson(slides, 960, 672);
        scene(json);
        syncRows(json);
        // enqueue (direct executor) keeps going until the whole deck is done, MAX per pass
        service.enqueue("ill");
        assertEquals(slides, rows().stream().filter(r -> r.getStatus() == RenderAssetStatus.READY).count());
        verify(platform, times(slides)).renderSlide(any(), anyString(), anyDouble());
    }

    @Test
    void requestsThatArriveWhileAPassIsQueuedAreCoveredByThatSinglePass() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        RenditionRenderService coalescing = new RenditionRenderService(sketchRepository, assetRepository, fileService, SketchContentTestSupport.plain(), inliner,
                platform, txManager, "bucket", queued::add);
        String json = sceneJson(1, 960, 672);
        scene(json);
        syncRows(json);
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenThrow(new IllegalStateException("down"));   // FAILED rows are retried every pass

        coalescing.enqueue("ill");
        coalescing.enqueue("ill");
        coalescing.enqueue("ill");
        assertEquals(1, queued.size());                       // one task, not three
        queued.get(0).run();
        // the pass reads the latest saved state when it starts, so the two requests made while it waited need no rerun
        verify(platform, times(1)).renderSlide(any(), anyString(), anyDouble());

        coalescing.enqueue("ill");                             // finished: a new request queues a new task
        assertEquals(2, queued.size());
    }

    @Test
    void aRequestThatArrivesWhileAPassIsRunningCausesExactlyOneRerun() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        RenditionRenderService coalescing = new RenditionRenderService(sketchRepository, assetRepository, fileService, SketchContentTestSupport.plain(), inliner,
                platform, txManager, "bucket", queued::add);
        String json = sceneJson(1, 960, 672);
        scene(json);
        syncRows(json);
        // while the first render is in progress the slide is saved again twice: the pass that is running may have
        // missed those, so exactly one more pass must follow (not two)
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenAnswer(inv -> {
            coalescing.enqueue("ill");
            coalescing.enqueue("ill");
            throw new IllegalStateException("down");
        }).thenThrow(new IllegalStateException("down"));

        coalescing.enqueue("ill");
        queued.get(0).run();
        verify(platform, times(2)).renderSlide(any(), anyString(), anyDouble());
        assertEquals(1, queued.size());                       // the rerun happened inside the same task
    }

    @Test
    void differentSketchesAreNotCoalescedTogether() {
        List<Runnable> queued = new ArrayList<>();
        RenditionRenderService s = new RenditionRenderService(sketchRepository, assetRepository, fileService, SketchContentTestSupport.plain(), inliner,
                platform, txManager, "bucket", queued::add);
        s.enqueue("a");
        s.enqueue("b");
        assertEquals(2, queued.size());
    }

    // sanity: UUID import used by other tests in this class family
    @SuppressWarnings("unused")
    private static String id() {
        return UUID.randomUUID().toString();
    }
}
