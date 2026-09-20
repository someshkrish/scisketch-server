package com.scisketch.render.service;

import com.scisketch.render.modal.CloudExportTarget;
import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.CloudExportTargetRepository;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.service.cloud.CloudFile;
import com.scisketch.render.service.cloud.CloudFileNotFoundException;
import com.scisketch.render.service.cloud.CloudFolderNotFoundException;
import com.scisketch.render.service.cloud.CloudOverwriteRejectedException;
import com.scisketch.render.service.cloud.CloudStorageProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CloudDeliveryServiceTest {
    private static final byte[] BYTES = "file-bytes".getBytes();
    private static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";

    private ExportJobRepository jobRepository;
    private CloudExportTargetRepository targetRepository;
    private CloudConnectionService connectionService;
    private FileService fileService;
    private CloudStorageProvider drive;
    private CloudDeliveryService service;
    private Sketch sketch;
    private Users user;

    @BeforeEach
    void setUp() {
        jobRepository = mock(ExportJobRepository.class);
        targetRepository = mock(CloudExportTargetRepository.class);
        connectionService = mock(CloudConnectionService.class);
        fileService = mock(FileService.class);
        drive = mock(CloudStorageProvider.class);
        when(drive.provider()).thenReturn(CloudProvider.GOOGLE_DRIVE);
        service = new CloudDeliveryService(jobRepository, targetRepository, connectionService, fileService, List.of(drive));

        user = new Users();
        user.setId("u1");
        sketch = new Sketch();
        sketch.setName("My Sketch");

        when(fileService.download("file-1")).thenReturn(new ByteArrayInputStream(BYTES));
        when(connectionService.getValidAccessToken(user, CloudProvider.GOOGLE_DRIVE)).thenReturn("tok");
        when(targetRepository.findBySketchAndUserAndProviderAndFormat(any(), any(), any(), anyString()))
                .thenReturn(Optional.empty());
        when(targetRepository.findBySketchAndUserAndProvider(any(), any(), any())).thenReturn(List.of());
        when(targetRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(jobRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private ExportJob job(String format, String folderId, String resultFilename, String contentType) {
        ExportJob job = new ExportJob();
        job.setId("j1");
        job.setUser(user);
        job.setSketch(sketch);
        job.setFormat(format);
        job.setStatus("DELIVERING");
        job.setDestination("GOOGLE_DRIVE");
        job.setCloudFolderId(folderId);
        job.setCloudFolderName("Folder " + folderId);
        job.setResultFilename(resultFilename);
        job.setContentType(contentType);
        FileAsset file = new FileAsset();
        file.setId("file-1");
        job.setResultFile(file);
        when(jobRepository.findWithAssociationsById("j1")).thenReturn(Optional.of(job));
        return job;
    }

    private static CloudExportTarget target(String format, String folderId, String fileId) {
        CloudExportTarget t = new CloudExportTarget();
        t.setFormat(format);
        t.setProvider(CloudProvider.GOOGLE_DRIVE);
        t.setCloudFolderId(folderId);
        t.setCloudFileId(fileId);
        return t;
    }

    @Test
    void firstPptxDeliveryCreatesANativeSlidesFileNamedAfterTheSketchAndRemembersIt() {
        ExportJob job = job("pptx", "folderA", "abc.pptx", PPTX);
        when(drive.create(eq("tok"), eq("folderA"), eq("My Sketch"), eq(PPTX), eq(BYTES), eq(true)))
                .thenReturn(new CloudFile("new-1", "My Sketch", "https://docs.google.com/presentation/d/new-1/edit"));

        service.deliver("j1");

        assertEquals("COMPLETED", job.getStatus());
        assertEquals("https://docs.google.com/presentation/d/new-1/edit", job.getExternalFileUrl());
        assertNotNull(job.getCompletedAt());
        org.mockito.ArgumentCaptor<CloudExportTarget> saved = org.mockito.ArgumentCaptor.forClass(CloudExportTarget.class);
        verify(targetRepository).save(saved.capture());
        assertEquals("new-1", saved.getValue().getCloudFileId());
        assertEquals("folderA", saved.getValue().getCloudFolderId());
        assertEquals("pptx", saved.getValue().getFormat());
        verify(drive, never()).overwrite(any(), any(), any(), any());
    }

    @Test
    void nonPptxKeepsTheExtensionAndIsNotConverted() {
        job("pdf", "folderA", "abc.pdf", "application/pdf");
        when(drive.create(any(), any(), eq("My Sketch.pdf"), eq("application/pdf"), any(), eq(false)))
                .thenReturn(new CloudFile("p-1", "My Sketch.pdf", "https://drive.google.com/file/d/p-1/view"));

        service.deliver("j1");

        verify(drive).create("tok", "folderA", "My Sketch.pdf", "application/pdf", BYTES, false);
    }

    @Test
    void repeatDeliveryOverwritesTheSameFileInPlace() {
        ExportJob job = job("pptx", "folderA", "abc.pptx", PPTX);
        CloudExportTarget existing = target("pptx", "folderA", "old-1");
        when(targetRepository.findBySketchAndUserAndProviderAndFormat(sketch, user, CloudProvider.GOOGLE_DRIVE, "pptx"))
                .thenReturn(Optional.of(existing));
        when(drive.overwrite("tok", "old-1", PPTX, BYTES))
                .thenReturn(new CloudFile("old-1", "My Sketch", "https://docs.google.com/presentation/d/old-1/edit"));

        service.deliver("j1");

        assertEquals("COMPLETED", job.getStatus());
        assertEquals("https://docs.google.com/presentation/d/old-1/edit", job.getExternalFileUrl());
        verify(drive, never()).create(any(), any(), any(), any(), any(), anyBoolean());
        assertEquals("old-1", existing.getCloudFileId());
    }

    @Test
    void aDeletedFileIsRecreatedInTheSameFolder() {
        job("pptx", "folderA", "abc.pptx", PPTX);
        when(targetRepository.findBySketchAndUserAndProviderAndFormat(sketch, user, CloudProvider.GOOGLE_DRIVE, "pptx"))
                .thenReturn(Optional.of(target("pptx", "folderA", "old-1")));
        when(drive.overwrite(any(), eq("old-1"), any(), any())).thenThrow(new CloudFileNotFoundException());
        when(drive.create("tok", "folderA", "My Sketch", PPTX, BYTES, true))
                .thenReturn(new CloudFile("new-2", "My Sketch", "https://x/new-2"));

        service.deliver("j1");

        org.mockito.ArgumentCaptor<CloudExportTarget> saved = org.mockito.ArgumentCaptor.forClass(CloudExportTarget.class);
        verify(targetRepository).save(saved.capture());
        assertEquals("new-2", saved.getValue().getCloudFileId());
        verify(drive, never()).trashQuietly(any(), any());
    }

    @Test
    void anOverwriteDriveRefusesFallsBackToCreateAndTrashesTheOldFile() {
        ExportJob job = job("pptx", "folderA", "abc.pptx", PPTX);
        when(targetRepository.findBySketchAndUserAndProviderAndFormat(sketch, user, CloudProvider.GOOGLE_DRIVE, "pptx"))
                .thenReturn(Optional.of(target("pptx", "folderA", "old-1")));
        when(drive.overwrite(any(), eq("old-1"), any(), any())).thenThrow(new CloudOverwriteRejectedException());
        when(drive.create(any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(new CloudFile("new-3", "My Sketch", "https://x/new-3"));

        service.deliver("j1");

        assertEquals("COMPLETED", job.getStatus());
        verify(drive).trashQuietly("tok", "old-1");
    }

    @Test
    void changingTheFolderCreatesFreshAndResetsOtherFormatsToTheNewFolder() {
        job("pptx", "folderB", "abc.pptx", PPTX);
        CloudExportTarget samePptx = target("pptx", "folderA", "old-1");
        CloudExportTarget pdf = target("pdf", "folderA", "pdf-1");
        when(targetRepository.findBySketchAndUserAndProviderAndFormat(sketch, user, CloudProvider.GOOGLE_DRIVE, "pptx"))
                .thenReturn(Optional.of(samePptx));
        when(targetRepository.findBySketchAndUserAndProvider(sketch, user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(List.of(samePptx, pdf));
        when(drive.create("tok", "folderB", "My Sketch", PPTX, BYTES, true))
                .thenReturn(new CloudFile("b-1", "My Sketch", "https://x/b-1"));

        service.deliver("j1");

        verify(drive, never()).overwrite(any(), any(), any(), any());
        assertEquals("folderB", samePptx.getCloudFolderId());
        assertEquals("b-1", samePptx.getCloudFileId());
        assertEquals("folderB", pdf.getCloudFolderId());
        assertNull(pdf.getCloudFileId(), "the other format must not overwrite a file left in the old folder");
    }

    @Test
    void aMissingFolderFailsTheJobAndForgetsTheSavedFolder() {
        ExportJob job = job("pptx", "gone", "abc.pptx", PPTX);
        CloudExportTarget stale = target("pdf", "gone", "x");
        when(targetRepository.findBySketchAndUserAndProvider(sketch, user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(List.of(stale));
        when(drive.create(any(), any(), any(), any(), any(), anyBoolean())).thenThrow(new CloudFolderNotFoundException());

        service.deliver("j1");

        assertEquals("FAILED", job.getStatus());
        assertEquals("CLOUD_FOLDER_MISSING", job.getCloudErrorCode());
        verify(targetRepository).deleteAll(List.of(stale));
    }

    @Test
    void anExpiredConnectionFailsTheJobWithAReconnectCode() {
        ExportJob job = job("pptx", "folderA", "abc.pptx", PPTX);
        when(connectionService.getValidAccessToken(user, CloudProvider.GOOGLE_DRIVE))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "CLOUD_AUTH_EXPIRED"));

        service.deliver("j1");

        assertEquals("FAILED", job.getStatus());
        assertEquals("CLOUD_AUTH_EXPIRED", job.getCloudErrorCode());
        verify(drive, never()).create(any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void aProviderErrorKeepsItsCodeAndNeverExposesInternals() {
        ExportJob job = job("pptx", "folderA", "abc.pptx", PPTX);
        when(drive.create(any(), any(), any(), any(), any(), anyBoolean()))
                .thenThrow(new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "Google Drive rejected the upload"));

        service.deliver("j1");

        assertEquals("FAILED", job.getStatus());
        assertEquals("CLOUD_DELIVERY_FAILED", job.getCloudErrorCode());
    }

    @Test
    void anUnexpectedExceptionBecomesAGenericFailureNotACrash() {
        ExportJob job = job("pptx", "folderA", "abc.pptx", PPTX);
        when(fileService.download("file-1")).thenThrow(new IllegalStateException("s3 down"));

        service.deliver("j1");

        assertEquals("FAILED", job.getStatus());
        assertEquals("CLOUD_DELIVERY_FAILED", job.getCloudErrorCode());
        assertEquals(false, job.getErrorMessage().contains("s3 down"));
    }

    @Test
    void jobsThatAreNotDeliveringAreLeftAlone() {
        ExportJob job = job("pptx", "folderA", "abc.pptx", PPTX);
        job.setStatus("COMPLETED");

        service.deliver("j1");

        verify(drive, never()).create(any(), any(), any(), any(), any(), anyBoolean());
        verify(jobRepository, never()).save(any());
    }

    @Test
    void fileNamesAreSanitizedAndBounded() {
        Sketch s = new Sketch();
        s.setName("a/b:c*d?\"e<f>g|h\n");
        assertEquals("a_b_c_d__e_f_g_h_", CloudDeliveryService.fileName(s, "x.pdf", false).replace(".pdf", ""));
        s.setName("");
        assertEquals("SciSketch export.zip", CloudDeliveryService.fileName(s, "x.zip", false));
        s.setName("x".repeat(300));
        assertEquals(100, CloudDeliveryService.fileName(s, null, true).length());
    }
}
