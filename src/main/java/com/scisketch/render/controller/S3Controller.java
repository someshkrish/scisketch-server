package com.scisketch.render.controller;

import com.scisketch.render.security.S3KeyAccessPolicy;
import com.scisketch.render.service.S3Service;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

@RestController
@RequestMapping("/s3")
public class S3Controller {

    private final S3Service s3Service;
    private final S3KeyAccessPolicy s3KeyAccessPolicy;
    private final String defaultBucket;

    public S3Controller(S3Service s3Service,
                        S3KeyAccessPolicy s3KeyAccessPolicy,
                        @Value("${s3.bucket:protein-assets}") String defaultBucket) {
        this.s3Service = s3Service;
        this.s3KeyAccessPolicy = s3KeyAccessPolicy;
        this.defaultBucket = defaultBucket;
    }

    // Upload endpoint
    @PostMapping("/upload")
    public ResponseEntity<?> upload(@AuthenticationPrincipal String userId,
                                    @RequestParam("file") MultipartFile file) {
        try {
            // Never trust the client filename for the object key or temp path — sanitise and scope
            // the object under the caller's own namespace so uploads can't clobber other keys.
            String safeName = sanitizeFilename(file.getOriginalFilename());
            String key = "uploads/" + userId + "/" + UUID.randomUUID() + "_" + safeName;

            Path tempFile = Paths.get(System.getProperty("java.io.tmpdir"))
                    .resolve(UUID.randomUUID() + "_" + safeName);
            file.transferTo(tempFile.toFile());

            s3Service.uploadFile(defaultBucket, key, tempFile.toString());
            java.nio.file.Files.deleteIfExists(tempFile);

            return ResponseEntity.ok(java.util.Map.of("key", key));
        } catch (Exception e) {
            return ResponseEntity.internalServerError()
                    .body(java.util.Map.of("error", "Upload failed"));
        }
    }

    // Download endpoint
    @GetMapping("/download/**")
    public ResponseEntity<InputStreamResource> download(@AuthenticationPrincipal String userId,
                                                        HttpServletRequest request) {
        try {
            String key = request.getRequestURI()
                    .substring(request.getRequestURI().indexOf("/s3/download/") + "/s3/download/".length());
            key = java.net.URLDecoder.decode(key, java.nio.charset.StandardCharsets.UTF_8);

            // Reject traversal and cross-tenant reads of user-scoped objects.
            s3KeyAccessPolicy.assertReadable(userId, key);

            InputStream s3Stream = s3Service.downloadFile(defaultBucket, key);

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "inline; filename=\"" + key.substring(key.lastIndexOf('/') + 1) + "\"")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(new InputStreamResource(s3Stream));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).build();
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    /** Strips any directory component and unsafe characters from a client-supplied filename. */
    private static String sanitizeFilename(String original) {
        if (original == null || original.isBlank()) {
            return "upload.bin";
        }
        // Keep only the final path element, then whitelist safe characters.
        String base = Paths.get(original).getFileName().toString();
        String cleaned = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleaned.isBlank() || cleaned.equals(".") || cleaned.equals("..")) {
            return "upload.bin";
        }
        return cleaned;
    }
}
