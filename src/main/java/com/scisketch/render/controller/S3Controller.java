package com.scisketch.render.controller;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileService;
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

    private final FileService fileService;
    private final UsersRepository usersRepository;
    private final String defaultBucket;

    public S3Controller(FileService fileService,
                        UsersRepository usersRepository,
                        @Value("${s3.bucket:protein-assets}") String defaultBucket) {
        this.fileService = fileService;
        this.usersRepository = usersRepository;
        this.defaultBucket = defaultBucket;
    }

    // Upload endpoint
    @PostMapping("/upload")
    public ResponseEntity<?> upload(@AuthenticationPrincipal String userId,
                                    @RequestParam("file") MultipartFile file) {
        try {
            Users user = usersRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

            // Never trust the client filename for the object key or temp path — sanitise and scope
            // the object under the caller's own namespace so uploads can't clobber other keys.
            String safeName = sanitizeFilename(file.getOriginalFilename());
            String key = "uploads/" + userId + "/" + UUID.randomUUID() + "_" + safeName;

            Path tempFile = Paths.get(System.getProperty("java.io.tmpdir"))
                    .resolve(UUID.randomUUID() + "_" + safeName);
            file.transferTo(tempFile.toFile());

            FileAsset uploaded = fileService.uploadFile(defaultBucket, key, tempFile.toString(),
                    java.nio.file.Files.size(tempFile), file.getContentType(), user, FileCategory.UPLOAD);
            java.nio.file.Files.deleteIfExists(tempFile);

            return ResponseEntity.ok(java.util.Map.of("fileId", uploaded.getId()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(java.util.Map.of("error", e.getReason() != null ? e.getReason() : "Upload failed"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError()
                    .body(java.util.Map.of("error", "Upload failed"));
        }
    }

    // Download endpoint — resolves a fileId to its stored object, checking ownership.
    @GetMapping("/download/{fileId}")
    public ResponseEntity<InputStreamResource> download(@AuthenticationPrincipal String userId,
                                                        @PathVariable String fileId) {
        try {
            FileAsset file = fileService.requireOwned(fileId, userId);
            InputStream s3Stream = fileService.download(fileId);

            String filename = file.getPath().substring(file.getPath().lastIndexOf('/') + 1);
            MediaType contentType = file.getContentType() != null
                    ? MediaType.parseMediaType(file.getContentType())
                    : MediaType.APPLICATION_OCTET_STREAM;

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                    .contentType(contentType)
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
