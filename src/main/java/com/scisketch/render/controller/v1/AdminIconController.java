package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Icon;
import com.scisketch.render.modal.IconPart;
import com.scisketch.render.modal.IconTag;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.IconCategoryRepository;
import com.scisketch.render.repository.IconPartRepository;
import com.scisketch.render.repository.IconRepository;
import com.scisketch.render.repository.IconSubcategoryRepository;
import com.scisketch.render.repository.IconTagRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.IconKeyCodec;
import com.scisketch.render.service.IconPartIndexer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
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
    private final IconTagRepository iconTagRepository;
    private final IconPartRepository iconPartRepository;
    private final IconPartIndexer iconPartIndexer;
    private final IconCategoryRepository iconCategoryRepository;
    private final IconSubcategoryRepository iconSubcategoryRepository;
    private final String defaultBucket;

    public AdminIconController(FileService fileService, FileAssetRepository fileAssetRepository,
            UsersRepository usersRepository, IconRepository iconRepository, IconTagRepository iconTagRepository,
            IconPartRepository iconPartRepository, IconPartIndexer iconPartIndexer,
            IconCategoryRepository iconCategoryRepository, IconSubcategoryRepository iconSubcategoryRepository,
            @Value("${s3.bucket:protein-assets}") String defaultBucket) {
        this.fileService = fileService;
        this.fileAssetRepository = fileAssetRepository;
        this.usersRepository = usersRepository;
        this.iconRepository = iconRepository;
        this.iconTagRepository = iconTagRepository;
        this.iconPartRepository = iconPartRepository;
        this.iconPartIndexer = iconPartIndexer;
        this.iconCategoryRepository = iconCategoryRepository;
        this.iconSubcategoryRepository = iconSubcategoryRepository;
        this.defaultBucket = defaultBucket;
    }

    // Accepts either a raw SVG file or the Phase 9f JSON artifact
    // (buildIconArtifact) — both arrive as an opaque multipart part, so no
    // format branching is needed on the server. subcategory/variant/tags
    // are optional at this API level: not every icon has a variant or a
    // secondary category. Each `tags` entry is "category" or
    // "category:subcategory" (Phase 11c) — one repeated form field per
    // tag, not a JSON body, since this is a multipart request.
    // @Transactional (Phase 11g): the part rows saved below need one, same
    // reasoning as rename()'s own comment.
    @Transactional
    @PostMapping
    public ResponseEntity<?> upload(@AuthenticationPrincipal String userId,
            @RequestParam("file") MultipartFile file,
            @RequestParam("name") String name,
            @RequestParam("category") String category,
            @RequestParam(value = "subcategory", required = false) String subcategory,
            @RequestParam(value = "variant", required = false) String variant,
            @RequestParam(value = "tags", required = false) List<String> tags) {
        try {
            Users admin = usersRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

            String assetSlug = requireSlug(name);
            String categorySlug = requireCategory(category);
            String subcategorySlug = requireSubcategoryIfPresent(categorySlug, subcategory);
            String variantSlug = IconKeyCodec.slugify(variant);
            List<String[]> parsedTags = parseTags(tags);

            String extension = IconKeyCodec.extensionOf(file.getOriginalFilename(), file.getContentType());
            String key = IconKeyCodec.buildOpaqueKey(extension);

            Path tempFile = Paths.get(System.getProperty("java.io.tmpdir"))
                    .resolve(UUID.randomUUID() + extension);
            file.transferTo(tempFile.toFile());
            // Captured before the temp file is deleted below — Phase 11g
            // indexes parts from these bytes once the Icon row exists.
            byte[] artifactBytes = Files.readAllBytes(tempFile);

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
            List<IconTag> savedTags = saveTags(icon, parsedTags);
            List<IconPart> savedParts = indexAndSaveParts(icon, artifactBytes);

            return ResponseEntity.ok(toDto(icon, savedTags, savedParts));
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
    // Phase 11g — the invariant fix: option C only works if republish
    // re-indexes parts. Before this, PUT never touched icon_parts at all,
    // so every derived row silently went stale on republish — option C's
    // "cannot drift from the artwork" promise didn't actually hold. A
    // legacy icon with no Icon row is a no-op here, not a 404: replace()
    // must keep working for it, as it did before this phase.
    @Transactional
    @PutMapping("/{fileId}")
    public ResponseEntity<?> replace(@PathVariable String fileId, @RequestParam("file") MultipartFile file) {
        try {
            byte[] bytes = file.getBytes();
            FileAsset updated = fileService.update(fileId, bytes, file.getContentType());

            iconRepository.findByFile_Id(fileId).ifPresent(icon -> {
                iconPartRepository.deleteByIcon_Id(icon.getId());
                indexAndSaveParts(icon, bytes);
            });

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
    // Phase 11c — `tags` is a full replace, same as every other field here:
    // the form always submits its complete current state, so a missing/
    // empty `tags` list means "no secondary tags," not "leave unchanged."
    // @Transactional is required here (not just style): deleteByIcon_Id is
    // a derived delete query, executed via EntityManager.remove() per row,
    // which throws TransactionRequiredException without an active
    // transaction around it — unlike save()/findById(), which each get
    // their own transaction for free from Spring Data's CrudRepository
    // proxy.
    @Transactional
    @PatchMapping("/{fileId}")
    public ResponseEntity<?> rename(@PathVariable String fileId,
            @RequestParam("name") String name,
            @RequestParam("category") String category,
            @RequestParam(value = "subcategory", required = false) String subcategory,
            @RequestParam(value = "variant", required = false) String variant,
            @RequestParam(value = "tags", required = false) List<String> tags) {
        try {
            Icon icon = iconRepository.findByFile_Id(fileId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Icon not found"));

            String assetSlug = requireSlug(name);
            String categorySlug = requireCategory(category);
            String subcategorySlug = requireSubcategoryIfPresent(categorySlug, subcategory);
            String variantSlug = IconKeyCodec.slugify(variant);
            List<String[]> parsedTags = parseTags(tags);

            icon.setAssetSlug(assetSlug);
            icon.setCategorySlug(categorySlug);
            icon.setSubcategorySlug(subcategorySlug);
            icon.setVariant(variantSlug);
            icon.setCanonicalName(IconKeyCodec.buildCanonicalName(categorySlug, assetSlug, variantSlug));
            icon = iconRepository.save(icon);

            iconTagRepository.deleteByIcon_Id(icon.getId());
            List<IconTag> savedTags = saveTags(icon, parsedTags);
            // No icon_parts write here -- the bytes didn't change, so the
            // part set didn't change; only canonical names would, and
            // those are computed in the DTO below, never stored.
            List<IconPart> parts = iconPartRepository.findByIcon_IdOrderBySortOrderAsc(icon.getId());

            return ResponseEntity.ok(toDto(icon, savedTags, parts));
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
        Icon icon = iconRepository.findByFile_Id(file.getId()).orElse(null);
        List<IconTag> tags = icon == null ? List.of() : iconTagRepository.findByIcon_Id(icon.getId());
        List<IconPart> parts = icon == null ? List.of() : iconPartRepository.findByIcon_IdOrderBySortOrderAsc(icon.getId());
        return IconKeyCodec.toDto(file, icon, tags, parts);
    }

    private static Map<String, Object> toDto(Icon icon, List<IconTag> tags, List<IconPart> parts) {
        return IconKeyCodec.toDto(icon.getFile(), icon, tags, parts);
    }

    /**
     * Parses parts from an icon's just-written bytes and saves them. Never
     * lets an indexing failure fail the publish itself — the indexer
     * already never throws (see its own class doc), but this is the one
     * place both hook points funnel through, so any future change to that
     * contract still can't take the publish down with it.
     */
    private List<IconPart> indexAndSaveParts(Icon icon, byte[] bytes) {
        try {
            return iconPartIndexer.parse(bytes).stream().map(parsed -> {
                IconPart part = new IconPart();
                part.setIcon(icon);
                part.setNodeId(parsed.nodeId());
                part.setPartSlug(parsed.slug());
                part.setPartName(parsed.name());
                part.setSortOrder(parsed.sortOrder());
                return iconPartRepository.save(part);
            }).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * Each raw entry is "category" or "category:subcategory" — validated the
     * same way the primary category/subcategory are, so a bad secondary tag
     * 400s cleanly instead of hitting the FK constraint.
     */
    private List<String[]> parseTags(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        return raw.stream()
                .filter(entry -> entry != null && !entry.isBlank())
                .map(entry -> {
                    int colon = entry.indexOf(':');
                    String rawCategory = colon >= 0 ? entry.substring(0, colon) : entry;
                    String rawSubcategory = colon >= 0 ? entry.substring(colon + 1) : null;
                    String categorySlug = requireCategory(rawCategory);
                    String subcategorySlug = requireSubcategoryIfPresent(categorySlug, rawSubcategory);
                    return new String[] { categorySlug, subcategorySlug };
                })
                .toList();
    }

    private List<IconTag> saveTags(Icon icon, List<String[]> parsedTags) {
        return parsedTags.stream().map(pair -> {
            IconTag tag = new IconTag();
            tag.setIcon(icon);
            tag.setCategorySlug(pair[0]);
            tag.setSubcategorySlug(pair[1]);
            return iconTagRepository.save(tag);
        }).toList();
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
