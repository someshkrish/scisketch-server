package com.scisketch.render.service;

import com.scisketch.render.modal.CloudExportTarget;
import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.CloudStorageConnection;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.CloudExportTargetRepository;
import com.scisketch.render.repository.CloudStorageConnectionRepository;
import com.scisketch.render.service.cloud.CloudStorageProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CloudDestinationServiceTest {
    private CloudExportTargetRepository targets;
    private CloudStorageConnectionRepository connections;
    private CloudDestinationService service;
    private final Sketch sketch = new Sketch();
    private final Users user = new Users();

    @BeforeEach
    void setUp() {
        targets = mock(CloudExportTargetRepository.class);
        connections = mock(CloudStorageConnectionRepository.class);
        CloudStorageProvider drive = mock(CloudStorageProvider.class);
        when(drive.provider()).thenReturn(CloudProvider.GOOGLE_DRIVE);
        service = new CloudDestinationService(targets, connections, List.of(drive));
        user.setId("u1");
        when(connections.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(Optional.of(new CloudStorageConnection()));
        when(targets.findBySketchAndUserAndProviderAndFormat(sketch, user, CloudProvider.GOOGLE_DRIVE, "pptx"))
                .thenReturn(Optional.empty());
        when(targets.findBySketchAndUserAndProvider(sketch, user, CloudProvider.GOOGLE_DRIVE)).thenReturn(List.of());
    }

    private static CloudExportTarget target(String folderId, String folderName) {
        CloudExportTarget t = new CloudExportTarget();
        t.setCloudFolderId(folderId);
        t.setCloudFolderName(folderName);
        return t;
    }

    private static CloudRequestException failure(Runnable r) {
        return assertThrows(CloudRequestException.class, r::run);
    }

    @Test
    void downloadIsNotACloudDestination() {
        assertTrue(service.resolve(sketch, user, "pdf", null, null).isEmpty());
        assertTrue(service.resolve(sketch, user, "pdf", "", null).isEmpty());
        assertTrue(service.resolve(sketch, user, "pdf", "download", null).isEmpty());
    }

    @Test
    void unknownDestinationIs400() {
        CloudRequestException e = failure(() -> service.resolve(sketch, user, "pdf", "DROPBOX", null));
        assertEquals(400, e.getStatus());
        assertEquals("CLOUD_DESTINATION_INVALID", e.getCode());
    }

    @Test
    void aProviderWithoutAnImplementationIsUnsupported() {
        CloudRequestException e = failure(() -> service.resolve(sketch, user, "pdf", "ONEDRIVE", null));
        assertEquals("CLOUD_PROVIDER_UNSUPPORTED", e.getCode());
    }

    @Test
    void notConnectedIs409() {
        Users other = new Users();
        other.setId("u2");
        when(connections.findByUserAndProvider(other, CloudProvider.GOOGLE_DRIVE)).thenReturn(Optional.empty());
        CloudRequestException e = failure(() -> service.resolve(sketch, other, "pptx", "GOOGLE_DRIVE", null));
        assertEquals(409, e.getStatus());
        assertEquals("CLOUD_NOT_CONNECTED", e.getCode());
    }

    @Test
    void firstExportWithNoFolderAsksForOne() {
        CloudRequestException e = failure(() -> service.resolve(sketch, user, "pptx", "GOOGLE_DRIVE", null));
        assertEquals(409, e.getStatus());
        assertEquals("CLOUD_FOLDER_REQUIRED", e.getCode());
    }

    @Test
    void aPickedFolderIsUsed() {
        var d = service.resolve(sketch, user, "pptx", "google_drive", Map.of("id", "abc-123_X", "name", " Papers ")).orElseThrow();
        assertEquals(CloudProvider.GOOGLE_DRIVE, d.provider());
        assertEquals("abc-123_X", d.folderId());
        assertEquals("Papers", d.folderName());
    }

    @Test
    void aPickedFolderWinsOverTheSavedOne() {
        when(targets.findBySketchAndUserAndProviderAndFormat(sketch, user, CloudProvider.GOOGLE_DRIVE, "pptx"))
                .thenReturn(Optional.of(target("old", "Old")));
        var d = service.resolve(sketch, user, "pptx", "GOOGLE_DRIVE", Map.of("id", "new", "name", "New")).orElseThrow();
        assertEquals("new", d.folderId());
    }

    @Test
    void theSavedFolderForThisFormatIsReused() {
        when(targets.findBySketchAndUserAndProviderAndFormat(sketch, user, CloudProvider.GOOGLE_DRIVE, "pptx"))
                .thenReturn(Optional.of(target("saved", "Saved")));
        var d = service.resolve(sketch, user, "PPTX", "GOOGLE_DRIVE", null).orElseThrow();
        assertEquals("saved", d.folderId());
        assertEquals("Saved", d.folderName());
    }

    @Test
    void aNewFormatReusesTheFolderChosenForAnotherFormatOfTheSameSketch() {
        when(targets.findBySketchAndUserAndProvider(sketch, user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(List.of(target("shared-folder", "Shared")));
        var d = service.resolve(sketch, user, "pptx", "GOOGLE_DRIVE", null).orElseThrow();
        assertEquals("shared-folder", d.folderId());
    }

    @Test
    void malformedFolderIdsAreRejected() {
        for (Object bad : new Object[]{Map.of("id", "a b"), Map.of("id", "../x"), Map.of("id", ""),
                Map.of("id", "x".repeat(300)), Map.of("name", "no id"), Map.of("id", 5)}) {
            CloudRequestException e = failure(() -> service.resolve(sketch, user, "pptx", "GOOGLE_DRIVE", bad));
            assertEquals("CLOUD_FOLDER_INVALID", e.getCode());
        }
    }
}
