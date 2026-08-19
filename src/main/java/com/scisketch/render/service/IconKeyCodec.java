package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Icon;
import com.scisketch.render.modal.IconPart;
import com.scisketch.render.modal.IconTag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Slug/name helpers for icons, plus the S3 key scheme.
 *
 * <p><b>Phase 11b superseded the encoded-key scheme</b> (2026-08-17/
 * 2026-08-18 decision: name/category lived in the S3 key —
 * {@code icons/<category-slug>/<uuid>_<name-slug>.<ext>}). That decision
 * named its own trigger for revisiting it — search, per-icon metadata,
 * secondary tags — and the taxonomy document (Phase 11) met it the same
 * day. An icon's identity now lives in the {@code icons} table (see
 * {@link com.scisketch.render.modal.Icon}); the S3 key is opaque —
 * {@code icons/<uuid>.<ext>} — built by {@link #buildOpaqueKey}.</p>
 *
 * <p>{@link #parseLegacyPath} is kept only as a runtime fallback for any
 * icon published before 11b (encoded-key shape) that has no {@code icons}
 * row — so it still lists correctly rather than erroring or vanishing.
 * There is no data migration converting these; the table was empty when
 * V5 shipped, so in practice there is nothing to fall back for, but the
 * method stays correct regardless of when/where V5 first runs.</p>
 */
public final class IconKeyCodec {

    private IconKeyCodec() {
    }

    /** The only key shape written from Phase 11b onward — carries no identity, just an id and extension. */
    public static String buildOpaqueKey(String extension) {
        return "icons/" + UUID.randomUUID() + extension;
    }

    /** {@code category.asset.final[.variant]} — the whole, assembled icon. See {@link #buildPartCanonicalName} for a part's {@code layer}-typed name. */
    public static String buildCanonicalName(String categorySlug, String assetSlug, String variant) {
        String base = categorySlug + "." + assetSlug + ".final";
        return (variant == null || variant.isBlank()) ? base : base + "." + variant;
    }

    /**
     * {@code category.asset.layer.part} — a part's canonical name (Phase
     * 11g). No variant segment: §3.1's index 3 is a *component* when the
     * type is {@code layer}, not a variant (documented defect 3, the same
     * rule 11d's filename parser already follows). Computed here rather
     * than stored on {@code icon_parts}, so a {@code PATCH} that
     * recategorises the parent can't leave a part's name stale.
     */
    public static String buildPartCanonicalName(String categorySlug, String assetSlug, String partSlug) {
        return categorySlug + "." + assetSlug + ".layer." + partSlug;
    }

    private static final Pattern UUID_PREFIX = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}_");

    private static String stripUuidPrefix(String stem) {
        return UUID_PREFIX.matcher(stem).replaceFirst("");
    }

    /** Whitespace -> underscore, then drops anything outside [A-Za-z0-9_-]. Null/blank in, null out. */
    public static String slugify(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.trim().replaceAll("\\s+", "_").replaceAll("[^A-Za-z0-9_-]", "");
        if (cleaned.isBlank()) {
            return null;
        }
        return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
    }

    /** Inverse of the one lossy transform slugify applies (whitespace -> underscore). */
    public static String unslugify(String slug) {
        return slug.replace('_', ' ');
    }

    public static String extensionOf(String originalFilename, String contentType) {
        if (originalFilename != null) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot > 0 && dot < originalFilename.length() - 1) {
                return originalFilename.substring(dot);
            }
        }
        if ("application/json".equals(contentType)) {
            return ".json";
        }
        return ".svg";
    }

    /**
     * Shared DTO builder for both AdminIconController and PublicIconController:
     * an Icon row's fields when one exists (11b onward), falling back to
     * {@link #parseLegacyPath} for any icon published before 11b that has none.
     */
    public static Map<String, Object> toDto(FileAsset file, Icon icon) {
        if (icon == null) {
            return parseLegacyPath(file);
        }
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("fileId", file.getId());
        dto.put("name", unslugify(icon.getAssetSlug()));
        dto.put("category", icon.getCategorySlug());
        dto.put("subcategory", icon.getSubcategorySlug());
        dto.put("variant", icon.getVariant());
        dto.put("canonicalName", icon.getCanonicalName());
        dto.put("contentType", file.getContentType() != null ? file.getContentType() : "");
        dto.put("sizeMb", file.getSizeMb());
        dto.put("createdAt", file.getCreatedAt().toString());
        return dto;
    }

    /**
     * Phase 11e — same as the two-arg {@link #toDto(FileAsset, Icon)} but also
     * attaches the icon's secondary tags, so AdminIconController and
     * PublicIconController (which needs them from 11e onward, for the icon
     * panel's OR-matching) build this identically rather than each
     * hand-rolling the same `dto.put("tags", ...)` step.
     */
    public static Map<String, Object> toDto(FileAsset file, Icon icon, List<IconTag> tags) {
        Map<String, Object> dto = toDto(file, icon);
        dto.put("tags", icon == null ? List.of() : tagsDto(tags));
        return dto;
    }

    /**
     * Phase 11g — same as the three-arg {@link #toDto(FileAsset, Icon, List)}
     * but also attaches the icon's indexed parts, following the same
     * overload-delegation pattern 11e set for tags rather than hand-rolling
     * a fourth copy of `dto.put(...)` in each controller.
     */
    public static Map<String, Object> toDto(FileAsset file, Icon icon, List<IconTag> tags, List<IconPart> parts) {
        Map<String, Object> dto = toDto(file, icon, tags);
        dto.put("parts", icon == null ? List.of() : partsDto(icon, parts));
        return dto;
    }

    /** Phase 11c — an icon's secondary category/subcategory tags, in the shape the client expects. */
    public static List<Map<String, Object>> tagsDto(List<IconTag> tags) {
        return tags.stream().map(IconKeyCodec::tagDto).toList();
    }

    private static Map<String, Object> tagDto(IconTag tag) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("category", tag.getCategorySlug());
        dto.put("subcategory", tag.getSubcategorySlug());
        return dto;
    }

    /** Phase 11g — an icon's indexed parts, in the shape the client expects. */
    public static List<Map<String, Object>> partsDto(Icon icon, List<IconPart> parts) {
        return parts.stream().map(part -> partDto(icon, part)).toList();
    }

    private static Map<String, Object> partDto(Icon icon, IconPart part) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("nodeId", part.getNodeId());
        dto.put("name", part.getPartName());
        dto.put("slug", part.getPartSlug());
        dto.put("canonicalName",
                buildPartCanonicalName(icon.getCategorySlug(), icon.getAssetSlug(), part.getPartSlug()));
        return dto;
    }

    // Pre-11b path is either "icons/<category>/<uuid>_<name>.<ext>" (3f/11a)
    // or the pre-3f shape "icons/<uuid>_<originalFilename>" (no category
    // segment) -- both handled, decoding category=null for the latter.
    public static Map<String, Object> parseLegacyPath(FileAsset file) {
        String[] parts = file.getPath().split("/");
        String category = null;
        String filename;
        if (parts.length >= 3) {
            category = unslugify(parts[1]);
            filename = parts[2];
        } else {
            filename = parts[parts.length - 1];
        }

        int dot = filename.lastIndexOf('.');
        String stem = dot > 0 ? filename.substring(0, dot) : filename;
        String name = unslugify(stripUuidPrefix(stem));

        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("fileId", file.getId());
        dto.put("name", name);
        dto.put("category", category);
        dto.put("subcategory", null);
        dto.put("variant", null);
        dto.put("canonicalName", null);
        dto.put("contentType", file.getContentType() != null ? file.getContentType() : "");
        dto.put("sizeMb", file.getSizeMb());
        dto.put("createdAt", file.getCreatedAt().toString());
        return dto;
    }
}
