package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.PublishedSketchRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.service.CloudDeliveryService;
import com.scisketch.render.service.FileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for the unified export/thumbnail callback
 * handling -- specifically the behavior that changed when both handlers were moved onto the
 * shared JobStatus/RemoteFileResult extractors: a COMPLETED report with an incomplete result
 * is now rejected with 400 in BOTH handlers (previously the export handler silently accepted
 * it, leaving the job marked COMPLETED with no registered file).
 *
 * <p>Caller authentication/authorization (the signed service token, {@code
 * @RequireServiceCaller}) is no longer this controller's concern -- see {@code
 * InternalAuthFilterTest} and {@code RequireServiceCallerInterceptorTest} -- so these tests call
 * the handler methods directly with no token parameter.</p>
 */
class InternalCallbackControllerTest {

    private ExportJobRepository exportJobRepository;
    private SketchRepository sketchRepository;
    private PublishedSketchRepository publishedSketchRepository;
    private FileService fileService;
    private CloudDeliveryService cloudDeliveryService;
    private InternalCallbackController controller;

    @BeforeEach
    void setUp() {
        exportJobRepository = mock(ExportJobRepository.class);
        sketchRepository = mock(SketchRepository.class);
        publishedSketchRepository = mock(PublishedSketchRepository.class);
        fileService = mock(FileService.class);
        cloudDeliveryService = mock(CloudDeliveryService.class);
        controller = new InternalCallbackController(exportJobRepository, sketchRepository,
                publishedSketchRepository, fileService, cloudDeliveryService);
        ReflectionTestUtils.setField(controller, "assetsBucket", "protein-assets");
        ReflectionTestUtils.setField(controller, "downloadBucket", "sketch-download");
    }

    private static ExportJob jobWithId(String id) {
        ExportJob job = new ExportJob();
        job.setId(id);
        job.setUser(new Users());
        return job;
    }

    // ---- exports: basic validation ---------------------------------------------------------

    @Test
    void exportCallbackRejectsUnknownStatus() {
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(jobWithId("j1")));
        ResponseEntity<?> resp = controller.handleExportCallback(Map.of("jobId", "j1", "status", "BOGUS"));
        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
    }

    @Test
    void exportCallbackAcceptsStatusCaseInsensitively() {
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(jobWithId("j1")));
        ResponseEntity<?> resp = controller.handleExportCallback(Map.of("jobId", "j1", "status", "running"));
        assertEquals(HttpStatus.OK, resp.getStatusCode());
    }

    // ---- exports: the behavior that changed -----------------------------------------------

    @Test
    void exportCompletedWithoutResultIsRejectedNotSilentlyAccepted() {
        ExportJob job = jobWithId("j1");
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(job));

        ResponseEntity<?> resp = controller.handleExportCallback(Map.of("jobId", "j1", "status", "COMPLETED"));

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        assertNull(job.getResultFile(), "job must NOT be marked complete with a file when the result is missing");
        verify(exportJobRepository, never()).save(any());
        verify(fileService, never()).registerExisting(any(), any(), anyLong(), any(), any(), any());
    }

    @Test
    void exportCompletedWithBlankS3KeyIsRejected() {
        ExportJob job = jobWithId("j1");
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(job));
        Map<String, Object> payload = Map.of(
                "jobId", "j1", "status", "COMPLETED",
                "result", Map.of("s3Key", "", "contentType", "application/pdf", "sizeBytes", 100, "filename", "x.pdf"));

        ResponseEntity<?> resp = controller.handleExportCallback(payload);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        assertNull(job.getStatus(), "job status must be untouched when the result fails validation");
    }

    @Test
    void exportCompletedWithFullResultRegistersFileAndSavesJob() {
        ExportJob job = jobWithId("j1");
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(job));
        FileAsset registered = new FileAsset();
        when(fileService.registerExisting(eq("sketch-download"), eq("exports/j1/x.pdf"), eq(100L),
                eq("application/pdf"), any(), eq(FileCategory.EXPORT))).thenReturn(registered);

        Map<String, Object> payload = Map.of(
                "jobId", "j1", "status", "COMPLETED",
                "result", Map.of("s3Key", "exports/j1/x.pdf", "contentType", "application/pdf",
                        "sizeBytes", 100, "filename", "x.pdf"));

        ResponseEntity<?> resp = controller.handleExportCallback(payload);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals("COMPLETED", job.getStatus());
        assertEquals(registered, job.getResultFile());
        assertEquals("x.pdf", job.getResultFilename());
        assertEquals("application/pdf", job.getContentType());
        verify(exportJobRepository).save(job);
    }

    @Test
    void downloadExportCompletionNeverTriggersCloudDelivery() {
        ExportJob job = jobWithId("j1");
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(job));
        when(fileService.registerExisting(any(), any(), anyLong(), any(), any(), any())).thenReturn(new FileAsset());

        controller.handleExportCallback(Map.of("jobId", "j1", "status", "COMPLETED",
                "result", Map.of("s3Key", "exports/j1/x.pdf", "contentType", "application/pdf",
                        "sizeBytes", 100, "filename", "x.pdf")));

        assertEquals("COMPLETED", job.getStatus());
        verify(cloudDeliveryService, never()).deliverAsync(any());
    }

    @Test
    void cloudExportCompletionParksJobInDeliveringAndHandsOffAfterSave() {
        ExportJob job = jobWithId("j1");
        job.setDestination("GOOGLE_DRIVE");
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(job));
        when(fileService.registerExisting(any(), any(), anyLong(), any(), any(), any())).thenReturn(new FileAsset());

        ResponseEntity<?> resp = controller.handleExportCallback(Map.of("jobId", "j1", "status", "COMPLETED",
                "result", Map.of("s3Key", "exports/j1/x.pptx", "contentType", "application/pdf",
                        "sizeBytes", 100, "filename", "x.pptx")));

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals("DELIVERING", job.getStatus());
        assertNull(job.getCompletedAt(), "completedAt is set only once delivery finishes");
        org.mockito.InOrder order = org.mockito.Mockito.inOrder(exportJobRepository, cloudDeliveryService);
        order.verify(exportJobRepository).save(job);
        order.verify(cloudDeliveryService).deliverAsync("j1");
    }

    @Test
    void cloudExportFailureIsNotHandedToDelivery() {
        ExportJob job = jobWithId("j1");
        job.setDestination("GOOGLE_DRIVE");
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(job));

        controller.handleExportCallback(Map.of("jobId", "j1", "status", "FAILED", "error", "boom"));

        assertEquals("FAILED", job.getStatus());
        verify(cloudDeliveryService, never()).deliverAsync(any());
    }

    @Test
    void exportFailedSetsErrorMessageWithoutTouchingFileFields() {
        ExportJob job = jobWithId("j1");
        when(exportJobRepository.findById("j1")).thenReturn(Optional.of(job));

        controller.handleExportCallback(Map.of("jobId", "j1", "status", "FAILED", "error", "boom"));

        assertEquals("FAILED", job.getStatus());
        assertEquals("boom", job.getErrorMessage());
        assertNull(job.getResultFile());
    }

    // ---- thumbnails: same shared extractor, same required-field set -----------------------

    @Test
    void thumbnailCompletedWithoutKeyIsRejected() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("sketchId", "s1");
        payload.put("status", "COMPLETED");

        ResponseEntity<?> resp = controller.handleThumbnailCallback(payload);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        verify(sketchRepository, never()).save(any());
    }

    @Test
    void thumbnailCompletedWithoutSizeIsRejected() {
        Map<String, Object> payload = Map.of("sketchId", "s1", "status", "COMPLETED",
                "thumbnailKey", "sketches/u/s1/thumbnail.png");

        ResponseEntity<?> resp = controller.handleThumbnailCallback(payload);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
    }

    @Test
    void thumbnailCompletedWithoutContentTypeDefaultsToImagePng() {
        Sketch sketch = new Sketch();
        sketch.setOwner(new Users());
        when(sketchRepository.findById("s1")).thenReturn(Optional.of(sketch));
        FileAsset registered = new FileAsset();
        when(fileService.registerExisting(eq("protein-assets"), eq("sketches/u/s1/thumbnail.png"), eq(100L),
                eq("image/png"), any(), eq(FileCategory.SKETCH))).thenReturn(registered);

        Map<String, Object> payload = Map.of("sketchId", "s1", "status", "COMPLETED",
                "thumbnailKey", "sketches/u/s1/thumbnail.png", "sizeBytes", 100);

        ResponseEntity<?> resp = controller.handleThumbnailCallback(payload);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals(registered, sketch.getThumbnailFile());
    }

    @Test
    void thumbnailNonCompletedStatusIsAcceptedButNotAppliedNorValidated() {
        // A RUNNING/FAILED thumbnail status needs no thumbnailKey at all -- confirms the
        // shared RemoteFileResult check only runs on the COMPLETED branch, matching the
        // original handler's early return for non-completed statuses.
        Map<String, Object> payload = Map.of("sketchId", "s1", "status", "RUNNING");

        ResponseEntity<?> resp = controller.handleThumbnailCallback(payload);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals(Map.of("success", false, "message", "Status not completed"), resp.getBody());
    }

    @Test
    void thumbnailSketchNotFoundFallsBackToPublishedSketchOrElse404() {
        when(sketchRepository.findById("missing")).thenReturn(Optional.empty());
        when(publishedSketchRepository.findById("missing")).thenReturn(Optional.empty());

        Map<String, Object> payload = Map.of("sketchId", "missing", "status", "COMPLETED",
                "thumbnailKey", "k", "sizeBytes", 1, "contentType", "image/png");

        ResponseEntity<?> resp = controller.handleThumbnailCallback(payload);

        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode());
    }
}
