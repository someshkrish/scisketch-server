package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.service.CloudDestinationService;
import com.scisketch.render.service.CloudRequestException;
import com.scisketch.render.service.ExportService;
import com.scisketch.render.service.FileService;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/sketch/v1")
public class ExportController {
    private static final Logger LOGGER = Logger.getLogger(ExportController.class.getName());

    private final ExportService exportService;
    private final ExportJobRepository exportJobRepository;
    private final SketchRepository sketchRepository;
    private final UsersRepository usersRepository;
    private final FileService fileService;
    private final CloudDestinationService cloudDestinationService;

    public ExportController(ExportService exportService,
                            ExportJobRepository exportJobRepository,
                            SketchRepository sketchRepository,
                            UsersRepository usersRepository,
                            FileService fileService,
                            CloudDestinationService cloudDestinationService) {
        this.exportService = exportService;
        this.exportJobRepository = exportJobRepository;
        this.sketchRepository = sketchRepository;
        this.usersRepository = usersRepository;
        this.fileService = fileService;
        this.cloudDestinationService = cloudDestinationService;
    }

    @PostMapping("/{sketchId}/exports")
    public ResponseEntity<?> createExportJob(
            @AuthenticationPrincipal String userId,
            @PathVariable String sketchId,
            @RequestBody Map<String, Object> body) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(sketchId, user);

            String format = (String) body.getOrDefault("format", "pdf");
            List<String> slideIds = (List<String>) body.get("slideIds");
            Map<String, Object> exportOptions = (Map<String, Object>) body.get("options");

            boolean isSlideExport = !"csv".equalsIgnoreCase(format) && !"png".equalsIgnoreCase(format) && !"jpeg".equalsIgnoreCase(format);
            if (isSlideExport && (slideIds == null || slideIds.isEmpty())) {
                return ResponseEntity.badRequest().body(Map.of("error", "slideIds required"));
            }


            // Resolved BEFORE the job exists so a missing connection/folder is a clean 4xx with a
            // machine-readable code, not a FAILED job.
            CloudDestinationService.CloudDestination destination = cloudDestinationService
                    .resolve(sketch, user, format, (String) body.get("destination"), body.get("cloudFolder"))
                    .orElse(null);

            ExportJob job = exportService.createExportJob(sketch, user, format, slideIds, exportOptions, destination);

            return ResponseEntity.accepted().body(Map.of(
                    "jobId", job.getId(),
                    "status", job.getStatus()
            ));
        } catch (CloudRequestException e) {
            return ResponseEntity.status(e.getStatus()).body(Map.of("code", e.getCode(), "error", e.getMessage()));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to create export job: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @TokenScope("export:create")
    @GetMapping("/exports/{jobId}")
    public ResponseEntity<?> getExportJobStatus(
            @AuthenticationPrincipal String userId,
            @PathVariable String jobId) {
        try {
            Users user = resolveUser(userId);
            ExportJob job = exportJobRepository.findByIdAndUser(jobId, user)
                    .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "Job not found"));

            String downloadUrl = null;
            if (!job.isCloudDestination() && "COMPLETED".equalsIgnoreCase(job.getStatus()) && job.getResultFile() != null) {
                downloadUrl = fileService.presignedDownloadUrl(
                        job.getResultFile().getId(),
                        job.getResultFilename(),
                        job.getContentType()
                );
            }

            return ResponseEntity.ok(Map.of(
                    "jobId", job.getId(),
                    "status", job.getStatus(),
                    "format", job.getFormat(),
                    "downloadUrl", downloadUrl != null ? downloadUrl : "",
                    "errorMessage", job.getErrorMessage() != null ? job.getErrorMessage() : "",
                    "destination", job.getDestination(),
                    "externalFileUrl", job.getExternalFileUrl() != null ? job.getExternalFileUrl() : "",
                    "cloudErrorCode", job.getCloudErrorCode() != null ? job.getCloudErrorCode() : ""
            ));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to get export job status: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PublicEndpoint
    @GetMapping("/exports/download/{filename}")
    public ResponseEntity<Resource> downloadExportFile(@PathVariable String filename) {
        try {
            Path file = Paths.get("/app/tmp/exports").resolve(filename).normalize();
            if (!file.startsWith("/app/tmp/exports")) {
                return ResponseEntity.badRequest().build();
            }

            Resource resource = new UrlResource(file.toUri());
            if (resource.exists() || resource.isReadable()) {
                String contentType = filename.endsWith(".pdf") ? "application/pdf" :
                                     filename.endsWith(".pptx") ? "application/vnd.openxmlformats-officedocument.presentationml.presentation" :
                                     filename.endsWith(".png") ? "image/png" :
                                     filename.endsWith(".zip") ? "application/zip" :
                                     "application/octet-stream";
                return ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(contentType))
                        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                        .body(resource);
            } else {
                return ResponseEntity.notFound().build();
            }
        } catch (Exception e) {
            LOGGER.severe("Error serving file: " + e.getMessage());
            return ResponseEntity.internalServerError().build();
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private Sketch resolveSketch(String id, Users owner) {
        return sketchRepository.findById(id)
                .filter(s -> s.getOwner().getId().equals(owner.getId()))
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND,
                        "Sketch not found or access denied"));
    }
}
