package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.SketchFileRef;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.SketchFileRefRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for SketchFileRefService: what the scan collects, and which references a save
 * may add, keep or drop (including the rule that a saving user cannot register a file they
 * could not already read).
 */
class SketchFileRefServiceTest {

    private static final String A = "11111111-1111-1111-1111-111111111111";
    private static final String B = "22222222-2222-2222-2222-222222222222";
    private static final String C = "33333333-3333-3333-3333-333333333333";

    private SketchFileRefRepository refRepository;
    private FileAssetRepository fileAssetRepository;
    private FileAccessService fileAccessService;
    private SketchFileRefService service;

    @BeforeEach
    void setUp() {
        refRepository = mock(SketchFileRefRepository.class);
        fileAssetRepository = mock(FileAssetRepository.class);
        fileAccessService = mock(FileAccessService.class);
        service = new SketchFileRefService(refRepository, fileAssetRepository, fileAccessService, mock(FileService.class));
    }

    private static FileAsset file(String id) {
        FileAsset f = new FileAsset();
        f.setId(id);
        return f;
    }

    // ---- scan --------------------------------------------------------------------------

    @Test
    void scanFindsUrlFormAndBareIdFormAnywhereInTheTree() {
        Object sceneGraph = Map.of("layers", List.of(Map.of(
                "id", "slide-x",
                "nodes", List.of(
                        Map.of("type", "image", "properties", Map.of("url", "/api/s3/download/" + A)),
                        Map.of("type", "protein", "pdbFileKey", B)))));
        assertEquals(Set.of(A, B), SketchFileRefService.extractCandidateIds(sceneGraph));
    }

    @Test
    void scanLowerCasesAndDeduplicates() {
        Object sceneGraph = List.of("/s3/download/" + A.toUpperCase(), "/s3/download/" + A);
        assertEquals(Set.of(A), SketchFileRefService.extractCandidateIds(sceneGraph));
    }

    @Test
    void scanSkipsDataUrlsAndIgnoresMapKeys() {
        Object sceneGraph = Map.of(
                A, "not-an-id",                              // a UUID used as a KEY is ignored
                "inline", "data:image/png;base64," + B);    // data: URLs are skipped entirely
        assertTrue(SketchFileRefService.extractCandidateIds(sceneGraph).isEmpty());
    }

    @Test
    void scanIgnoresStringsWithoutUuids() {
        Object sceneGraph = Map.of("title", "Slide 1", "n", 5, "url", "/api/s3/download/not-a-uuid");
        assertTrue(SketchFileRefService.extractCandidateIds(sceneGraph).isEmpty());
    }

    @Test
    void scanIsCappedAtMaxCandidates() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < SketchFileRefService.MAX_CANDIDATES + 50; i++) {
            sb.append(String.format("%08x-0000-0000-0000-%012x ", i, i));
        }
        assertEquals(SketchFileRefService.MAX_CANDIDATES, SketchFileRefService.extractCandidateIds(sb.toString()).size());
    }

    // ---- sync --------------------------------------------------------------------------

    @Test
    void addsReferenceForNewFileTheSavingUserCanRead() {
        when(refRepository.findFileIdsBySketchId("s1")).thenReturn(List.of());
        FileAsset fa = file(A);
        when(fileAssetRepository.findAllById(any())).thenReturn(List.of(fa));
        when(fileAccessService.canRead(fa, "saver")).thenReturn(true);

        SketchFileRefService.SyncResult r = service.syncRefs("s1", "saver", Map.of("url", "/api/s3/download/" + A));

        assertEquals(1, r.added());
        assertEquals(0, r.skipped());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SketchFileRef>> captor = ArgumentCaptor.forClass(List.class);
        verify(refRepository).saveAll(captor.capture());
        assertEquals(A, captor.getValue().get(0).getFileId());
        assertEquals("s1", captor.getValue().get(0).getSketchId());
    }

    @Test
    void doesNotRecordAFileTheSavingUserCannotRead() {
        // The anti-forgery rule: typing someone else's file id into a scene graph must not make it readable.
        when(refRepository.findFileIdsBySketchId("s1")).thenReturn(List.of());
        FileAsset victim = file(A);
        when(fileAssetRepository.findAllById(any())).thenReturn(List.of(victim));
        when(fileAccessService.canRead(victim, "attacker")).thenReturn(false);

        SketchFileRefService.SyncResult r = service.syncRefs("s1", "attacker", Map.of("url", "/api/s3/download/" + A));

        assertEquals(0, r.added());
        assertEquals(1, r.skipped());
        verify(refRepository, never()).saveAll(anyIterable());
    }

    @Test
    void ignoresCandidatesThatAreNotRealFiles() {
        when(refRepository.findFileIdsBySketchId("s1")).thenReturn(List.of());
        when(fileAssetRepository.findAllById(any())).thenReturn(List.of()); // e.g. a slide id

        SketchFileRefService.SyncResult r = service.syncRefs("s1", "saver", Map.of("id", A));

        assertEquals(0, r.added());
        assertEquals(0, r.skipped());
        verify(refRepository, never()).saveAll(anyIterable());
    }

    @Test
    void removesReferencesNoLongerInTheSceneGraph() {
        when(refRepository.findFileIdsBySketchId("s1")).thenReturn(List.of(A, B));

        SketchFileRefService.SyncResult r = service.syncRefs("s1", "saver", Map.of("url", "/api/s3/download/" + A));

        assertEquals(1, r.removed());
        verify(refRepository).deleteBySketchIdAndFileIds(eq("s1"), eq(List.of(B)));
    }

    @Test
    void keepsExistingReferencesWithoutRecheckingTheSaver() {
        // A collaborator saving must not drop (or re-validate) the owner's images already recorded.
        when(refRepository.findFileIdsBySketchId("s1")).thenReturn(List.of(A));

        SketchFileRefService.SyncResult r = service.syncRefs("s1", "editor", Map.of("url", "/api/s3/download/" + A));

        assertEquals(0, r.added());
        assertEquals(0, r.removed());
        verify(fileAssetRepository, never()).findAllById(anyCollection());
        verify(fileAccessService, never()).canRead(any(), any());
    }

    @Test
    void unchangedSaveWritesNothing() {
        when(refRepository.findFileIdsBySketchId("s1")).thenReturn(List.of(A, B));

        service.syncRefs("s1", "saver", List.of("/s3/download/" + A, "/s3/download/" + B));

        verify(refRepository, never()).saveAll(anyIterable());
        verify(refRepository, never()).deleteBySketchIdAndFileIds(any(), anyCollection());
    }

    @Test
    void emptySceneGraphClearsAllReferences() {
        when(refRepository.findFileIdsBySketchId("s1")).thenReturn(List.of(A, C));

        SketchFileRefService.SyncResult r = service.syncRefs("s1", "saver", Map.of());

        assertEquals(2, r.removed());
    }
}
