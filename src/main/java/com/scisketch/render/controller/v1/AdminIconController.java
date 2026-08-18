package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.IconKeyCodec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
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
 * Admin ingest, listing, and management for icons "published by SciSketch" —
 * a FileAsset with category=ICON, isPublic=true, and nothing else
 * (2026-08-15 decision, option (c): no PublishedSketch involvement). Gated
 * entirely by SecurityConfig's existing /admin/** -> ROLE_ADMIN rule, so no
 * per-method check is needed here. Retrieval of a published icon's bytes by
 * an ordinary user reuses S3Controller's existing /s3/download/{fileId} —
 * FileService.requireOwned() already short-circuits on isPublic(), so no
 * new download endpoint is needed. The read-only listing any signed-in user
 * needs (Phase 3e) lives separately in {@code PublicIconController}, since
 * this whole controller sits under the ADMIN-only /admin/** prefix.
 *
 * <p>Key encoding/decoding (name/category live in the S3 key, Phase 3f) is
 * shared with {@code PublicIconController} via {@link IconKeyCodec} so the
 * two never drift.</p>
 *
 * <p>Phase 3g (2026-08-18) adds management on top of that key scheme: {@code
 * PUT} replaces bytes in place (same key, {@link FileService#update}),
 * {@code PATCH} renames/recategorises — which, given the key-based scheme,
 * means moving the S3 object to a new key ({@link FileService#moveKey}),
 * the one accepted cost of not using a separate table (see Decisions,
 * 2026-08-18) — and {@code DELETE} unpublishes ({@link FileService#delete}).
 * </p>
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
            @RequestParam("file") MultipartFile file,
            @RequestParam("name") String name,
            @RequestParam("category") String category) {
        try {
            Users admin = usersRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

            String nameSlug = requireSlug(name);
            String categorySlug = requireSlug(category);

            String extension = IconKeyCodec.extensionOf(file.getOriginalFilename(), file.getContentType());
            String key = IconKeyCodec.buildKey(categorySlug, nameSlug, extension);

            Path tempFile = Paths.get(System.getProperty("java.io.tmpdir"))
                    .resolve(UUID.randomUUID() + "_" + nameSlug + extension);
            file.transferTo(tempFile.toFile());

            FileAsset uploaded;
            try {
                uploaded = fileService.uploadFile(defaultBucket, key, tempFile.toString(),
                        Files.size(tempFile), file.getContentType(), admin, FileCategory.ICON, true);
            } finally {
                Files.deleteIfExists(tempFile);
            }

            return ResponseEntity.ok(IconKeyCodec.toDto(uploaded));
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
        return ResponseEntity.ok(icons.stream().map(IconKeyCodec::toDto).toList());
    }

    // Replaces the bytes behind an already-published icon (e.g. republishing
    // an edited version from the admin editor) — same fileId, same key, so
    // no second `files` row and no S3 move.
    @PutMapping("/{fileId}")
    public ResponseEntity<?> replace(@PathVariable String fileId, @RequestParam("file") MultipartFile file) {
        try {
            byte[] bytes = file.getBytes();
            FileAsset updated = fileService.update(fileId, bytes, file.getContentType());
            return ResponseEntity.ok(IconKeyCodec.toDto(updated));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Replace failed"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "Replace failed"));
        }
    }

    // Renames/recategorises — moves the S3 object to a new key carrying the
    // new name/category slugs (the accepted cost of the key-based scheme;
    // see class doc) and updates the same row's path in place.
    @PatchMapping("/{fileId}")
    public ResponseEntity<?> rename(@PathVariable String fileId,
            @RequestParam("name") String name,
            @RequestParam("category") String category) {
        try {
            FileAsset existing = fileAssetRepository.findById(fileId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Icon not found"));

            String nameSlug = requireSlug(name);
            String categorySlug = requireSlug(category);
            String extension = IconKeyCodec.extensionOfPath(existing.getPath());
            String newKey = IconKeyCodec.buildKey(categorySlug, nameSlug, extension);

            FileAsset moved = fileService.moveKey(fileId, newKey);
            return ResponseEntity.ok(IconKeyCodec.toDto(moved));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Rename failed"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "Rename failed"));
        }
    }

    // Unpublishes — removes both the S3 object and the `files` row, so the
    // icon disappears from this listing and /s3/download/{fileId} 404s.
    @DeleteMapping("/{fileId}")
    public ResponseEntity<?> unpublish(@PathVariable String fileId) {
        fileService.delete(fileId);
        return ResponseEntity.noContent().build();
    }

    /** Throws 400 on a blank/unusable name or category rather than silently truncating to nothing. */
    private static String requireSlug(String raw) {
        String slug = IconKeyCodec.slugify(raw);
        if (slug == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name and category are required");
        }
        return slug;
    }
}
