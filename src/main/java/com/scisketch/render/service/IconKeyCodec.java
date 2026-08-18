package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Shared encode/decode for the icon-identity scheme Phase 3f introduced:
 * an icon's display name and category live in its S3 key —
 * {@code icons/<category-slug>/<uuid>_<name-slug>.<ext>} — rather than a new
 * column/table, keeping "a FileAsset and nothing else" (2026-08-17, option
 * (c)) literally true. Used by both {@code AdminIconController} (manages
 * icons) and {@code PublicIconController} (Phase 3e, read-only for any
 * signed-in user) so the two never drift on how a key is built or parsed.
 *
 * <p>The slug *is* the display name: recovered by reversing the one
 * transform applied going in (whitespace -&gt; underscore), not by storing
 * the original separately, so punctuation typed by the admin (parentheses,
 * commas, etc.) does not survive the round trip — see Decisions,
 * 2026-08-18. Keys written before this scheme existed have no category
 * segment; {@link #toDto} handles both shapes.</p>
 */
public final class IconKeyCodec {

    private IconKeyCodec() {
    }

    public static String buildKey(String categorySlug, String nameSlug, String extension) {
        return "icons/" + categorySlug + "/" + UUID.randomUUID() + "_" + nameSlug + extension;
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

    public static String extensionOfPath(String path) {
        String filename = path.substring(path.lastIndexOf('/') + 1);
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(dot) : ".svg";
    }

    // Path is either "icons/<category>/<uuid>_<name>.<ext>" (3f onward) or the
    // pre-3f shape "icons/<uuid>_<originalFilename>" — the latter has no
    // category segment, so it decodes with category=null rather than erroring.
    public static Map<String, Object> toDto(FileAsset file) {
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
        dto.put("contentType", file.getContentType() != null ? file.getContentType() : "");
        dto.put("sizeMb", file.getSizeMb());
        dto.put("createdAt", file.getCreatedAt().toString());
        return dto;
    }
}
