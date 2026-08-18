package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Icon;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.IconCategoryRepository;
import com.scisketch.render.repository.IconRepository;
import com.scisketch.render.repository.IconSubcategoryRepository;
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
 * a FileAsset with category=ICON, isPublic=true (2026-08-15 decision,
 * option (c): no PublishedSketch involvement), plus (Phase 11b) a matching
 * {@link Icon} row carrying its taxonomy identity. Gated entirely by
 * SecurityConfig's existing /admin/** -> ROLE_ADMIN rule, so no per-method
 * check is needed here. Retrieval of a published icon's bytes by an
 * ordinary user reuses S3Controller's existing /s3/download/{fileId} —
 * FileService.requireOwned() already short-circuits on isPublic(), so no
 * new download endpoint is needed. The read-only listing any signed-in user
 * needs (Phase 3e) lives separately in {@code PublicIconController}, since
 * this whole controller sits under the ADMIN-only /admin/** prefix.
 *
 * <p><b>Phase 11b superseded the S3-key-encoding scheme</b> Phase 3f/3g
 * built: name/category now live in the {@code icons} table, not the key
 * (which is now opaque, {@link IconKeyCodec#buildOpaqueKey}). This is why
 * {@code PATCH} (rename/recategorise) is now a pure column update — no S3
 * move — where 3g's version had to copy the object to a new key. Any icon
 * published before 11b has no {@code Icon} row; {@code list()} falls back
 * to {@link IconKeyCodec#parseLegacyPath} for those rather than erroring.
 * </p>
 */
@RestController
@RequestMapping("/admin/v1/icons")
public class AdminIconController {

    private final FileService fileService;
    private final FileAssetRepository fileAssetRepository;
    private final UsersRepository usersRepository;
    private final IconRepository iconRepository;
    private final IconCategoryRepository iconCategoryRepository;
    private final IconSubcategoryRepository iconSubcategoryRepository;
    private final String defaultBucket;

    public AdminIconController(FileService fileService, FileAssetRepository fileAssetRepository,
            UsersRepository usersRepository, IconRepository iconRepository,
            IconCategoryRepository iconCategoryRepository, IconSubcategoryRepository iconSubcategoryRepository,
            @Value("${s3.bucket:protein-assets}") String defaultBucket) {
        this.fileService = fileService;
        this.fileAssetRepository = fileAssetRepository;
        this.usersRepository = usersRepository;
        this.iconRepository = iconRepository;
        this.iconCategoryRepository = iconCategoryRepository;
        this.iconSubcategoryRepository = iconSubcategoryRepository;
        this.defaultBucket = defaultBucket;
    }

    // Accepts either a raw SVG file or the Phase 9f JSON artifact
    // (buildIconArtifact) — both arrive as an opaque multipart part, so no
    // format branching is needed on the server. subcategory/variant are
    // optional at this API level: the client doesn't send subcategory yet
    // (11c wires that up), and not every icon has a variant.
    @PostMapping
    public ResponseEntity<?> upload(@AuthenticationPrincipal String userId,
            @RequestParam("file") MultipartFile file,
            @RequestParam("name") String name,
            @RequestParam("category") String category,
            @RequestParam(value = "subcategory", required = false) String subcategory,
            @RequestParam(value = "variant", required = false) String variant) {
        try {
            Users admin = usersRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

            String assetSlug = requireSlug(name);
            String categorySlug = requireCategory(category);
            String subcategorySlug = requireSubcategoryIfPresent(categorySlug, subcategory);
            String variantSlug = IconKeyCodec.slugify(variant);

            String extension = IconKeyCodec.extensionOf(file.getOriginalFilename(), file.getContentType());
            String key = IconKeyCodec.buildOpaqueKey(extension);

            Path tempFile = Paths.get(System.getProperty("java.io.tmpdir"))
                    .resolve(UUID.randomUUID() + extension);
            file.transferTo(tempFile.toFile());

            FileAsset uploaded;
            try {
                uploaded = fileService.uploadFile(defaultBucket, key, tempFile.toString(),
                        Files.size(tempFile), file.getContentType(), admin, FileCategory.ICON, true);
            } finally {
                Files.deleteIfExists(tempFile);
            }

            Icon icon = new Icon();
            icon.setFile(uploaded);
            icon.setAssetSlug(assetSlug);
            icon.setCategorySlug(categorySlug);
            icon.setSubcategorySlug(subcategorySlug);
            icon.setVariant(variantSlug);
            icon.setCanonicalName(IconKeyCodec.buildCanonicalName(categorySlug, assetSlug, variantSlug));
            icon = iconRepository.save(icon);

            return ResponseEntity.ok(toDto(icon));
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
        return ResponseEntity.ok(icons.stream().map(this::toDtoForFile).toList());
    }

    // Replaces the bytes behind an already-published icon (e.g. republishing
    // an edited version from the admin editor) — same fileId, same key, so
    // no second `files` row.
    @PutMapping("/{fileId}")
    public ResponseEntity<?> replace(@PathVariable String fileId, @RequestParam("file") MultipartFile file) {
        try {
            byte[] bytes = file.getBytes();
            FileAsset updated = fileService.update(fileId, bytes, file.getContentType());
            return ResponseEntity.ok(toDtoForFile(updated));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Replace failed"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "Replace failed"));
        }
    }

    // Renames/recategorises — Phase 11b makes this a pure column update on
    // the icons row; the S3 key is opaque and untouched (unlike 3g's
    // key-encoded version, which had to copy the object to a new key).
    // Only icons with an Icon row (11b onward) can be renamed this way; a
    // legacy key-encoded icon has none yet — republishing supersedes it
    // rather than renaming in place, which is out of scope here.
    @PatchMapping("/{fileId}")
    public ResponseEntity<?> rename(@PathVariable String fileId,
            @RequestParam("name") String name,
            @RequestParam("category") String category,
            @RequestParam(value = "subcategory", required = false) String subcategory,
            @RequestParam(value = "variant", required = false) String variant) {
        try {
            Icon icon = iconRepository.findByFile_Id(fileId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Icon not found"));

            String assetSlug = requireSlug(name);
            String categorySlug = requireCategory(category);
            String subcategorySlug = requireSubcategoryIfPresent(categorySlug, subcategory);
            String variantSlug = IconKeyCodec.slugify(variant);

            icon.setAssetSlug(assetSlug);
            icon.setCategorySlug(categorySlug);
            icon.setSubcategorySlug(subcategorySlug);
            icon.setVariant(variantSlug);
            icon.setCanonicalName(IconKeyCodec.buildCanonicalName(categorySlug, assetSlug, variantSlug));
            icon = iconRepository.save(icon);

            return ResponseEntity.ok(toDto(icon));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Rename failed"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "Rename failed"));
        }
    }

    // Unpublishes — deletes the FileAsset row (removing the S3 object too);
    // the icons row cascades via its file_id FK (ON DELETE CASCADE), so the
    // icon disappears from this listing and /s3/download/{fileId} 404s.
    @DeleteMapping("/{fileId}")
    public ResponseEntity<?> unpublish(@PathVariable String fileId) {
        fileService.delete(fileId);
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> toDtoForFile(FileAsset file) {
        return IconKeyCodec.toDto(file, iconRepository.findByFile_Id(file.getId()).orElse(null));
    }

    private static Map<String, Object> toDto(Icon icon) {
        return IconKeyCodec.toDto(icon.getFile(), icon);
    }

    /** Throws 400 on a blank/unusable name rather than silently truncating to nothing. */
    private static String requireSlug(String raw) {
        String slug = IconKeyCodec.slugify(raw);
        if (slug == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name is required");
        }
        return slug;
    }

    /** Slugifies and checks the category exists in icon_categories — a clean 400 instead of the FK constraint's raw 500. */
    private String requireCategory(String raw) {
        String slug = IconKeyCodec.slugify(raw);
        if (slug == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Category is required");
        }
        if (!iconCategoryRepository.existsById(slug)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown category: " + slug);
        }
        return slug;
    }

    /** Null in, null out (subcategory is optional at this API level). Otherwise checks it belongs to categorySlug. */
    private String requireSubcategoryIfPresent(String categorySlug, String raw) {
        String slug = IconKeyCodec.slugify(raw);
        if (slug == null) {
            return null;
        }
        boolean exists = iconSubcategoryRepository.findAllByOrderByCategorySlugAscSortOrderAsc().stream()
                .anyMatch(s -> s.getCategorySlug().equals(categorySlug) && s.getSlug().equals(slug));
        if (!exists) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unknown subcategory: " + slug + " for category " + categorySlug);
        }
        return slug;
    }
}
