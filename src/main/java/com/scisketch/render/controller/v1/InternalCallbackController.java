package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.repository.ExportJobRepository;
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

    @Value("${export.callback.token}")
    private String callbackToken;

    public InternalCallbackController(ExportJobRepository exportJobRepository) {
        this.exportJobRepository = exportJobRepository;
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
                job.setResultS3Key((String) result.get("s3Key"));
                job.setResultFilename((String) result.get("filename"));
                job.setContentType((String) result.get("contentType"));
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
}
