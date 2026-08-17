package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin ingest and listing for icons "published by SciSketch" — a FileAsset
 * with category=ICON, isPublic=true, and nothing else (2026-08-15 decision,
 * option (c): no PublishedSketch involvement). Gated entirely by
 * SecurityConfig's existing /admin/** -> ROLE_ADMIN rule, so no per-method
 * check is needed here. Retrieval of a published icon's bytes by an
 * ordinary user reuses S3Controller's existing /s3/download/{fileId} —
 * FileService.requireOwned() already short-circuits on isPublic(), so no
 * new download endpoint is needed.
 */
@RestController
@RequestMapping("/admin/v1/icons")
public class AdminIconController {

    private final FileService fileService;
    private final FileAssetRepository fileAssetRepository;
    private final UsersRepository usersRepository;
    private final String defaultBucket;

    public AdminIconController(FileService fileService, FileAssetRepository fileAssetRepository,
            UsersRepository usersRepository, @Value("${s3.bucket:protein-assets}") String defaultBucket) {
        this.fileService = fileService;
        this.fileAssetRepository = fileAssetRepository;
        this.usersRepository = usersRepository;
        this.defaultBucket = defaultBucket;
    }

    // Accepts either a raw SVG file or the Phase 9f JSON artifact
    // (buildIconArtifact) — both arrive as an opaque multipart part, so no
    // format branching is needed on the server.
    @PostMapping
    public ResponseEntity<?> upload(@AuthenticationPrincipal String userId,
            @RequestParam("file") MultipartFile file) {
        try {
            Users admin = usersRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

            String safeName = sanitizeFilename(file.getOriginalFilename());
            String key = "icons/" + UUID.randomUUID() + "_" + safeName;

            Path tempFile = Paths.get(System.getProperty("java.io.tmpdir"))
                    .resolve(UUID.randomUUID() + "_" + safeName);
            file.transferTo(tempFile.toFile());

            FileAsset uploaded;
            try {
                uploaded = fileService.uploadFile(defaultBucket, key, tempFile.toString(),
                        Files.size(tempFile), file.getContentType(), admin, FileCategory.ICON, true);
            } finally {
                Files.deleteIfExists(tempFile);
            }

            return ResponseEntity.ok(toDto(uploaded));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Upload failed"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "Upload failed"));
        }
    }

    @GetMapping
    public ResponseEntity<?> list() {
        List<FileAsset> icons = fileAssetRepository.findByCategoryOrderByCreatedAtDesc(FileCategory.ICON);
        return ResponseEntity.ok(icons.stream().map(this::toDto).toList());
    }

    private Map<String, Object> toDto(FileAsset file) {
        String filename = file.getPath().substring(file.getPath().lastIndexOf('/') + 1);
        return Map.of(
                "fileId", file.getId(),
                "name", filename,
                "contentType", file.getContentType() != null ? file.getContentType() : "",
                "sizeMb", file.getSizeMb(),
                "createdAt", file.getCreatedAt().toString());
    }

    /** Strips any directory component and unsafe characters from a client-supplied filename. */
    private static String sanitizeFilename(String original) {
        if (original == null || original.isBlank()) {
            return "icon.svg";
        }
        String base = Paths.get(original).getFileName().toString();
        String cleaned = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleaned.isBlank() || cleaned.equals(".") || cleaned.equals("..")) {
            return "icon.svg";
        }
        return cleaned;
    }
}
