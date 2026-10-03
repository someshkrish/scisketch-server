package com.scisketch.render.service;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.DatasetRepository;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.repository.SketchFileRefRepository;
import com.scisketch.render.repository.SketchRenderAssetRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.SubDatasetRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for FileAccessService.requireReadable: public,
 * owner, "contained in a sketch the caller can view", the RENDITION rule, and the denials.
 * The sharing decision itself is AccessControlService's (mocked here) -- these tests pin that
 * FileAccessService defers to it on every request and never grants more than VIEW-or-better.
 */
class FileAccessServiceTest {

    private FileAssetRepository fileAssetRepository;
    private SketchFileRefRepository refRepository;
    private SketchRenderAssetRepository renderAssetRepository;
    private SketchRepository sketchRepository;
    private GraphRepository graphRepository;
    private DatasetRepository datasetRepository;
    private SubDatasetRepository subDatasetRepository;
    private AccessControlService accessControlService;
    private FileAccessService service;

    @BeforeEach
    void setUp() {
        fileAssetRepository = mock(FileAssetRepository.class);
        refRepository = mock(SketchFileRefRepository.class);
        renderAssetRepository = mock(SketchRenderAssetRepository.class);
        sketchRepository = mock(SketchRepository.class);
        graphRepository = mock(GraphRepository.class);
        datasetRepository = mock(DatasetRepository.class);
        subDatasetRepository = mock(SubDatasetRepository.class);
        accessControlService = mock(AccessControlService.class);
        service = new FileAccessService(fileAssetRepository, refRepository, renderAssetRepository,
                sketchRepository, graphRepository, datasetRepository, subDatasetRepository, accessControlService);
    }

    private static FileAsset file(String id, String ownerId, boolean isPublic, FileCategory category) {
        Users owner = new Users();
        owner.setId(ownerId);
        FileAsset f = new FileAsset();
        f.setId(id);
        f.setUser(owner);
        f.setPublic(isPublic);
        f.setCategory(category);
        return f;
    }

    private void stored(FileAsset f) {
        when(fileAssetRepository.findById(f.getId())).thenReturn(Optional.of(f));
    }

    @Test
    void unknownFileIs404() {
        when(fileAssetRepository.findById("nope")).thenReturn(Optional.empty());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.requireReadable("nope", "u1"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void publicFileIsReadableEvenWithoutUser() {
        stored(file("f1", "owner", true, FileCategory.PUBLISHED_TEMPLATE));
        assertEquals("f1", service.requireReadable("f1", null).getId());
        verify(refRepository, never()).findSketchIdsByFileId(any(), any());
    }

    @Test
    void ownerReadsOwnFileWithoutAnySharingLookup() {
        stored(file("f1", "owner", false, FileCategory.UPLOAD));
        assertEquals("f1", service.requireReadable("f1", "owner").getId());
        verify(refRepository, never()).findSketchIdsByFileId(any(), any());
    }

    @Test
    void anonymousCallerNeverReadsPrivateFileEvenIfReferenced() {
        stored(file("f1", "owner", false, FileCategory.UPLOAD));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.requireReadable("f1", null));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(refRepository, never()).findSketchIdsByFileId(any(), any());
    }

    @Test
    void viewerOfAContainingSketchCanRead() {
        stored(file("f1", "owner", false, FileCategory.UPLOAD));
        when(refRepository.findSketchIdsByFileId(eq("f1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "viewer")).thenReturn(AccessLevel.VIEW);
        assertEquals("f1", service.requireReadable("f1", "viewer").getId());
    }

    @Test
    void editorOfAContainingSketchCanRead() {
        stored(file("f1", "owner", false, FileCategory.UPLOAD));
        when(refRepository.findSketchIdsByFileId(eq("f1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "editor")).thenReturn(AccessLevel.EDIT);
        assertTrue(service.canRead(file("f1", "owner", false, FileCategory.UPLOAD), "editor"));
    }

    @Test
    void userWithNoAccessToAnyContainingSketchIsDenied() {
        stored(file("f1", "owner", false, FileCategory.UPLOAD));
        when(refRepository.findSketchIdsByFileId(eq("f1"), any())).thenReturn(List.of("sketch-1", "sketch-2"));
        when(accessControlService.resolveSketchAccess(any(), eq("stranger"))).thenReturn(AccessLevel.NONE);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.requireReadable("f1", "stranger"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void revokedShareDeniesOnTheNextRequest() {
        FileAsset f = file("f1", "owner", false, FileCategory.UPLOAD);
        when(refRepository.findSketchIdsByFileId(eq("f1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "viewer"))
                .thenReturn(AccessLevel.VIEW)
                .thenReturn(AccessLevel.NONE); // share revoked between the two requests
        assertTrue(service.canRead(f, "viewer"));
        assertFalse(service.canRead(f, "viewer"));
    }

    @Test
    void anyOneOfSeveralContainingSketchesIsEnough() {
        FileAsset f = file("f1", "owner", false, FileCategory.UPLOAD);
        when(refRepository.findSketchIdsByFileId(eq("f1"), any())).thenReturn(List.of("a", "b", "c"));
        when(accessControlService.resolveSketchAccess("a", "viewer")).thenReturn(AccessLevel.NONE);
        when(accessControlService.resolveSketchAccess("b", "viewer")).thenReturn(AccessLevel.VIEW);
        assertTrue(service.canRead(f, "viewer"));
        verify(accessControlService, never()).resolveSketchAccess("c", "viewer");
    }

    @Test
    void fileInNoSketchIsOwnerOnly() {
        FileAsset f = file("f1", "owner", false, FileCategory.UPLOAD);
        when(refRepository.findSketchIdsByFileId(eq("f1"), any())).thenReturn(List.of());
        assertFalse(service.canRead(f, "someone"));
    }

    @Test
    void renditionFileFollowsTheSketchItPreviews() {
        FileAsset f = file("r1", "owner", false, FileCategory.RENDITION);
        when(renderAssetRepository.findSketchIdsByLowFileId(eq("r1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "viewer")).thenReturn(AccessLevel.VIEW);
        assertTrue(service.canRead(f, "viewer"));
        // A RENDITION file is not looked up in the scene-graph reference list.
        verify(refRepository, never()).findSketchIdsByFileId(any(), any());
    }

    @Test
    void renditionFileIsDeniedWithoutAccessToItsSketch() {
        FileAsset f = file("r1", "owner", false, FileCategory.RENDITION);
        when(renderAssetRepository.findSketchIdsByLowFileId(eq("r1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "stranger")).thenReturn(AccessLevel.NONE);
        assertFalse(service.canRead(f, "stranger"));
    }

    @Test
    void thumbnailIsReadableByViewerOfItsSketch() {
        FileAsset f = file("t1", "owner", false, FileCategory.SKETCH);
        when(refRepository.findSketchIdsByFileId(eq("t1"), any())).thenReturn(List.of());
        when(sketchRepository.findIdsByThumbnailFileId(eq("t1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "viewer")).thenReturn(AccessLevel.VIEW);
        assertTrue(service.canRead(f, "viewer"));
    }

    @Test
    void thumbnailIsDeniedWithoutAccessToItsSketch() {
        FileAsset f = file("t1", "owner", false, FileCategory.SKETCH);
        when(sketchRepository.findIdsByThumbnailFileId(eq("t1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "stranger")).thenReturn(AccessLevel.NONE);
        assertFalse(service.canRead(f, "stranger"));
    }

    @Test
    void graphImageIsReadableByViewerOfTheGraphsSketch() {
        FileAsset f = file("g1", "owner", false, FileCategory.GRAPH);
        when(graphRepository.findProjectIdsByImageFileId(eq("g1"), any())).thenReturn(List.of("sketch-9"));
        when(accessControlService.resolveSketchAccess("sketch-9", "viewer")).thenReturn(AccessLevel.VIEW);
        assertTrue(service.canRead(f, "viewer"));
    }

    @Test
    void graphImageIsDeniedWithoutAccessToTheGraphsSketch() {
        FileAsset f = file("g1", "owner", false, FileCategory.GRAPH);
        when(graphRepository.findProjectIdsByImageFileId(eq("g1"), any())).thenReturn(List.of("sketch-9"));
        when(accessControlService.resolveSketchAccess("sketch-9", "stranger")).thenReturn(AccessLevel.NONE);
        assertFalse(service.canRead(f, "stranger"));
    }

    @Test
    void laterLookupsAreSkippedOnceAnEarlierOneGrantsAccess() {
        FileAsset f = file("f1", "owner", false, FileCategory.UPLOAD);
        when(refRepository.findSketchIdsByFileId(eq("f1"), any())).thenReturn(List.of("sketch-1"));
        when(accessControlService.resolveSketchAccess("sketch-1", "viewer")).thenReturn(AccessLevel.VIEW);
        assertTrue(service.canRead(f, "viewer"));
        verify(sketchRepository, never()).findIdsByThumbnailFileId(any(), any());
        verify(graphRepository, never()).findProjectIdsByImageFileId(any(), any());
    }

    @Test
    void subDatasetFileIsReadableByViewerOfTheSketchTheGraphBelongsTo() {
        FileAsset f = file("sd1", "owner", false, FileCategory.DATASET);
        when(subDatasetRepository.findProjectIdsByFileId(eq("sd1"), any())).thenReturn(List.of("sketch-4"));
        when(accessControlService.resolveSketchAccess("sketch-4", "viewer")).thenReturn(AccessLevel.VIEW);
        assertTrue(service.canRead(f, "viewer"));
    }

    @Test
    void datasetFileIsReadableByViewerButNotByAStranger() {
        FileAsset f = file("ds1", "owner", false, FileCategory.DATASET);
        when(datasetRepository.findProjectIdsByFileId(eq("ds1"), any())).thenReturn(List.of("sketch-4"));
        when(accessControlService.resolveSketchAccess("sketch-4", "viewer")).thenReturn(AccessLevel.VIEW);
        when(accessControlService.resolveSketchAccess("sketch-4", "stranger")).thenReturn(AccessLevel.NONE);
        assertTrue(service.canRead(f, "viewer"));
        assertFalse(service.canRead(f, "stranger"));
    }
}
