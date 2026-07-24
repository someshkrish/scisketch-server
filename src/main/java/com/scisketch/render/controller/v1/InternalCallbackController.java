package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.PublishedSketch;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.PublishedSketchRepository;
import com.scisketch.render.service.FileService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

@RestController
@RequestMapping("/internal/callbacks")
public class InternalCallbackController {
    private static final Logger LOGGER = Logger.getLogger(InternalCallbackController.class.getName());

    private final ExportJobRepository exportJobRepository;
    private final SketchRepository sketchRepository;
    private final PublishedSketchRepository publishedSketchRepository;
    private final FileService fileService;

    @Value("${export.callback.token}")
    private String callbackToken;

    @Value("${s3.bucket:protein-assets}")
    private String assetsBucket;

    @Value("${s3.bucket.download:sketch-download}")
    private String downloadBucket;

    public InternalCallbackController(ExportJobRepository exportJobRepository,
                                      SketchRepository sketchRepository,
                                      PublishedSketchRepository publishedSketchRepository,
                                      FileService fileService) {
        this.exportJobRepository = exportJobRepository;
        this.sketchRepository = sketchRepository;
        this.publishedSketchRepository = publishedSketchRepository;
        this.fileService = fileService;
    }

    @PostMapping("/exports")
    public ResponseEntity<?> handleExportCallback(
            @RequestHeader(value = "x-internal-callback-token", required = false) String token,
            @RequestBody Map<String, Object> payload) {
        
        if (token == null || !token.equals(callbackToken)) {
            LOGGER.warning("Invalid callback token provided");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Unauthorized"));
        }

        String jobId = (String) payload.get("jobId");
        String status = (String) payload.get("status");
        
        if (jobId == null || status == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "jobId and status are required"));
        }

        Optional<ExportJob> optionalJob = exportJobRepository.findById(jobId);
        if (optionalJob.isEmpty()) {
            LOGGER.warning("Export job not found: " + jobId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Job not found"));
        }

        ExportJob job = optionalJob.get();
        String upperStatus = status.toUpperCase();

        if (upperStatus.equals("RUNNING")) {
            job.setStatus("RUNNING");
            if (job.getStartedAt() == null) {
                job.setStartedAt(LocalDateTime.now());
            }
        } else if (upperStatus.equals("COMPLETED")) {
            job.setStatus("COMPLETED");
            job.setCompletedAt(LocalDateTime.now());
            
            // Extract result metadata
            Object resultObj = payload.get("result");
            if (resultObj instanceof Map) {
                Map<?, ?> result = (Map<?, ?>) resultObj;
                String resultKey = (String) result.get("s3Key");
                String resultContentType = (String) result.get("contentType");
                long resultSizeBytes = result.get("sizeBytes") instanceof Number
                        ? ((Number) result.get("sizeBytes")).longValue() : 0L;

                job.setResultFilename((String) result.get("filename"));
                job.setContentType(resultContentType);
                if (resultKey != null && !resultKey.isBlank()) {
                    job.setResultFile(
                            fileService.registerExisting(downloadBucket, resultKey, resultSizeBytes, resultContentType,
                                    job.getUser(), FileCategory.EXPORT));
                }
            }
        } else if (upperStatus.equals("FAILED")) {
            job.setStatus("FAILED");
            job.setCompletedAt(LocalDateTime.now());
            job.setErrorMessage((String) payload.get("error"));
        } else {
            LOGGER.warning("Unknown status received: " + status);
            return ResponseEntity.badRequest().body(Map.of("error", "Unknown status"));
        }

        exportJobRepository.save(job);
        LOGGER.info(String.format("Job %s updated to status %s", jobId, upperStatus));

        return ResponseEntity.ok(Map.of("success", true));
    }

    @PostMapping("/thumbnail")
    public ResponseEntity<?> handleThumbnailCallback(
            @RequestHeader(value = "x-internal-callback-token", required = false) String token,
            @RequestBody Map<String, Object> payload) {
        
        if (token == null || !token.equals(callbackToken)) {
            LOGGER.warning("Invalid callback token provided for thumbnail");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Unauthorized"));
        }

        String sketchId = (String) payload.get("sketchId");
        String status = (String) payload.get("status");
        String thumbnailKey = (String) payload.get("thumbnailKey");
        Object sizeBytesObj = payload.get("sizeBytes");
        long sizeBytes = sizeBytesObj instanceof Number ? ((Number) sizeBytesObj).longValue() : 0L;
        String thumbnailContentType = payload.get("contentType") instanceof String
                ? (String) payload.get("contentType") : "image/png";

        if (sketchId == null || status == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "sketchId and status are required"));
        }

        if (!"COMPLETED".equalsIgnoreCase(status)) {
            LOGGER.warning("Thumbnail generation status not completed: " + status);
            return ResponseEntity.ok(Map.of("success", false, "message", "Status not completed"));
        }

        if (thumbnailKey == null || thumbnailKey.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "thumbnailKey is required when status is completed"));
        }

        Optional<Sketch> optionalSketch = sketchRepository.findById(sketchId);
        if (optionalSketch.isEmpty()) {
            Optional<PublishedSketch> optionalPub = publishedSketchRepository.findById(sketchId);
            if (optionalPub.isPresent()) {
                PublishedSketch pub = optionalPub.get();
                FileAsset existingPubThumb = pub.getThumbnailFile();
                FileAsset thumbFile;
                if (existingPubThumb != null && existingPubThumb.getBucket().equals(assetsBucket)
                        && existingPubThumb.getPath().equals(thumbnailKey)) {
                    thumbFile = fileService.updateMetadata(existingPubThumb.getId(), sizeBytes, thumbnailContentType);
                } else {
                    // Published thumbnails must remain viewable by any browsing user.
                    thumbFile = fileService.registerExisting(assetsBucket, thumbnailKey, sizeBytes,
                            thumbnailContentType, pub.getSketch().getOwner(), FileCategory.PUBLISHED_TEMPLATE, true);
                }
                pub.setThumbnailFile(thumbFile);
                pub.setDemoFile(thumbFile);
                publishedSketchRepository.save(pub);
                LOGGER.info(String.format("PublishedSketch %s thumbnail and demo updated to %s", sketchId, thumbnailKey));
                return ResponseEntity.ok(Map.of("success", true));
            }
            LOGGER.warning("Sketch or PublishedSketch not found for thumbnail callback: " + sketchId);
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Sketch not found"));
        }

        Sketch sketch = optionalSketch.get();
        FileAsset existingThumb = sketch.getThumbnailFile();
        if (existingThumb != null && existingThumb.getBucket().equals(assetsBucket)
                && existingThumb.getPath().equals(thumbnailKey)) {
            // The async renderer overwrote the same key in place — just refresh bookkeeping.
            fileService.updateMetadata(existingThumb.getId(), sizeBytes, thumbnailContentType);
        } else {
            sketch.setThumbnailFile(
                    fileService.registerExisting(assetsBucket, thumbnailKey, sizeBytes, thumbnailContentType,
                            sketch.getOwner(), FileCategory.SKETCH));
        }
        sketchRepository.save(sketch);

        LOGGER.info(String.format("Sketch %s thumbnail updated to %s", sketchId, thumbnailKey));
        return ResponseEntity.ok(Map.of("success", true));
    }
}
