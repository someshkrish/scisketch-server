package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.PublishedSketch;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.PublishedSketchRepository;
import com.scisketch.render.service.CloudDeliveryService;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.JobStatus;
import com.scisketch.render.service.RemoteFileResult;
import com.scisketch.render.security.RequireServiceCaller;
import com.scisketch.render.filter.access.PublicEndpoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Caller identity is authenticated by {@link com.scisketch.render.filter.InternalAuthFilter}
 * (verifies the signed {@code x-internal-service-token}) and authorized against
 * {@link RequireServiceCaller} below by {@link com.scisketch.render.security.RequireServiceCallerInterceptor}
 * -- neither handler method re-checks a token itself.
 */
@RestController
@RequestMapping("/internal/callbacks")
@RequireServiceCaller("scisketch-platform")
@PublicEndpoint
public class InternalCallbackController {
    private static final Logger LOGGER = Logger.getLogger(InternalCallbackController.class.getName());

    private final ExportJobRepository exportJobRepository;
    private final SketchRepository sketchRepository;
    private final PublishedSketchRepository publishedSketchRepository;
    private final FileService fileService;
    private final CloudDeliveryService cloudDeliveryService;

    @Value("${s3.bucket:protein-assets}")
    private String assetsBucket;

    @Value("${s3.bucket.download:sketch-download}")
    private String downloadBucket;

    public InternalCallbackController(ExportJobRepository exportJobRepository,
                                      SketchRepository sketchRepository,
                                      PublishedSketchRepository publishedSketchRepository,
                                      FileService fileService,
                                      CloudDeliveryService cloudDeliveryService) {
        this.exportJobRepository = exportJobRepository;
        this.sketchRepository = sketchRepository;
        this.publishedSketchRepository = publishedSketchRepository;
        this.fileService = fileService;
        this.cloudDeliveryService = cloudDeliveryService;
    }

    /**
     * Every error response in this controller shares this one body shape ({"error": message})
     * regardless of whether it originated from a manual check here or from a
     * ResponseStatusException thrown deeper (e.g. RemoteFileResult.require) -- previously the
     * two callback handlers below each hand-rolled their own error bodies ad hoc.
     */
    private static ResponseEntity<?> errorResponse(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }

    private static ResponseEntity<?> errorResponse(ResponseStatusException e) {
        return errorResponse(HttpStatus.valueOf(e.getStatusCode().value()), e.getReason());
    }

    @PostMapping("/exports")
    public ResponseEntity<?> handleExportCallback(@RequestBody Map<String, Object> payload) {

        String jobId = (String) payload.get("jobId");
        String rawStatus = (String) payload.get("status");

        if (jobId == null || rawStatus == null) {
            return errorResponse(HttpStatus.BAD_REQUEST, "jobId and status are required");
        }

        Optional<ExportJob> optionalJob = exportJobRepository.findById(jobId);
        if (optionalJob.isEmpty()) {
            LOGGER.warning("Export job not found: " + jobId);
            return errorResponse(HttpStatus.NOT_FOUND, "Job not found");
        }

        Optional<JobStatus> parsedStatus = JobStatus.fromString(rawStatus);
        if (parsedStatus.isEmpty()) {
            LOGGER.warning("Unknown status received: " + rawStatus);
            return errorResponse(HttpStatus.BAD_REQUEST, "Unknown status");
        }

        ExportJob job = optionalJob.get();
        JobStatus status = parsedStatus.get();
        boolean deliverAfterSave = false;

        switch (status) {
            case RUNNING -> {
                job.setStatus("RUNNING");
                if (job.getStartedAt() == null) {
                    job.setStartedAt(LocalDateTime.now());
                }
            }
            case COMPLETED -> {
                // Validate BEFORE marking the job complete: a "completed" report with a
                // rejected/incomplete result must not leave the job silently marked done with
                // nothing to show for it (the previous behavior) -- it stays in its prior
                // state so a corrected retry can still succeed.
                Object resultObj = payload.get("result");
                if (!(resultObj instanceof Map<?, ?> result)) {
                    return errorResponse(HttpStatus.BAD_REQUEST, "result is required when status is COMPLETED");
                }

                RemoteFileResult file;
                String filename;
                try {
                    file = RemoteFileResult.require(result, "s3Key", "contentType", "sizeBytes", null);
                    filename = (String) result.get("filename");
                    if (filename == null || filename.isBlank()) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "filename is required when status is COMPLETED");
                    }
                } catch (ResponseStatusException e) {
                    return errorResponse(e);
                }

                // A cloud export is only done once it has been delivered: park it in DELIVERING and
                // let CloudDeliveryService finish it (COMPLETED/FAILED) after this callback returns.
                if (job.isCloudDestination()) {
                    job.setStatus(CloudDeliveryService.DELIVERING);
                    deliverAfterSave = true;
                } else {
                    job.setStatus("COMPLETED");
                    job.setCompletedAt(LocalDateTime.now());
                }
                job.setResultFilename(filename);
                job.setContentType(file.contentType());
                job.setResultFile(fileService.registerExisting(downloadBucket, file.key(), file.sizeBytes(),
                        file.contentType(), job.getUser(), FileCategory.EXPORT));
            }
            case FAILED -> {
                job.setStatus("FAILED");
                job.setCompletedAt(LocalDateTime.now());
                job.setErrorMessage((String) payload.get("error"));
            }
        }

        exportJobRepository.save(job);
        LOGGER.info(String.format("Job %s updated to status %s", jobId, status));
        if (deliverAfterSave) {
            cloudDeliveryService.deliverAsync(jobId);
        }

        return ResponseEntity.ok(Map.of("success", true));
    }

    @PostMapping("/thumbnail")
    public ResponseEntity<?> handleThumbnailCallback(@RequestBody Map<String, Object> payload) {

        String sketchId = (String) payload.get("sketchId");
        String rawStatus = (String) payload.get("status");

        if (sketchId == null || rawStatus == null) {
            return errorResponse(HttpStatus.BAD_REQUEST, "sketchId and status are required");
        }

        Optional<JobStatus> parsedStatus = JobStatus.fromString(rawStatus);
        if (parsedStatus.isEmpty()) {
            LOGGER.warning("Unknown status received for thumbnail: " + rawStatus);
            return errorResponse(HttpStatus.BAD_REQUEST, "Unknown status");
        }

        if (parsedStatus.get() != JobStatus.COMPLETED) {
            LOGGER.warning("Thumbnail generation status not completed: " + rawStatus);
            return ResponseEntity.ok(Map.of("success", false, "message", "Status not completed"));
        }

        // Same shared extractor as the export callback, same required-field set (key, content
        // type, positive size) -- content type still defaults to "image/png" when omitted,
        // preserving that one deliberate, benign leniency from the original handler; the key
        // itself is never defaultable and is now rejected consistently with exports rather
        // than via this handler's own previously-bespoke check.
        RemoteFileResult file;
        try {
            file = RemoteFileResult.require(payload, "thumbnailKey", "contentType", "sizeBytes", "image/png");
        } catch (ResponseStatusException e) {
            return errorResponse(e);
        }

        Optional<Sketch> optionalSketch = sketchRepository.findById(sketchId);
        if (optionalSketch.isEmpty()) {
            Optional<PublishedSketch> optionalPub = publishedSketchRepository.findById(sketchId);
            if (optionalPub.isPresent()) {
                PublishedSketch pub = optionalPub.get();
                FileAsset existingPubThumb = pub.getThumbnailFile();
                FileAsset thumbFile;
                if (existingPubThumb != null && existingPubThumb.getBucket().equals(assetsBucket)
                        && existingPubThumb.getPath().equals(file.key())) {
                    thumbFile = fileService.updateMetadata(existingPubThumb.getId(), file.sizeBytes(), file.contentType());
                } else {
                    // Published thumbnails must remain viewable by any browsing user.
                    thumbFile = fileService.registerExisting(assetsBucket, file.key(), file.sizeBytes(),
                            file.contentType(), pub.getSketch().getOwner(), FileCategory.PUBLISHED_TEMPLATE, true);
                }
                pub.setThumbnailFile(thumbFile);
                pub.setDemoFile(thumbFile);
                publishedSketchRepository.save(pub);
                LOGGER.info(String.format("PublishedSketch %s thumbnail and demo updated to %s", sketchId, file.key()));
                return ResponseEntity.ok(Map.of("success", true));
            }
            LOGGER.warning("Sketch or PublishedSketch not found for thumbnail callback: " + sketchId);
            return errorResponse(HttpStatus.NOT_FOUND, "Sketch not found");
        }

        Sketch sketch = optionalSketch.get();
        FileAsset existingThumb = sketch.getThumbnailFile();
        if (existingThumb != null && existingThumb.getBucket().equals(assetsBucket)
                && existingThumb.getPath().equals(file.key())) {
            // The async renderer overwrote the same key in place — just refresh bookkeeping.
            fileService.updateMetadata(existingThumb.getId(), file.sizeBytes(), file.contentType());
        } else {
            sketch.setThumbnailFile(
                    fileService.registerExisting(assetsBucket, file.key(), file.sizeBytes(), file.contentType(),
                            sketch.getOwner(), FileCategory.SKETCH));
        }
        sketchRepository.save(sketch);

        LOGGER.info(String.format("Sketch %s thumbnail updated to %s", sketchId, file.key()));
        return ResponseEntity.ok(Map.of("success", true));
    }
}
