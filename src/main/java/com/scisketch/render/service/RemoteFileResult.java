package com.scisketch.render.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * A file's location/size/type as reported by an external service (node-microservice,
 * scisketch-utils/scisketch-platform) after it finishes producing something.
 *
 * This replaces three independently-invented, INCONSISTENT parsers found across the
 * codebase: {@code InternalCallbackController.handleExportCallback} silently skipped
 * FileAsset registration whenever the reported {@code s3Key} was missing/blank (still
 * marked the job COMPLETED, still returned {@code {"success": true}}, no trace anything was
 * wrong); {@code handleThumbnailCallback}, in the SAME controller class, rejected a missing
 * {@code thumbnailKey} with an explicit 400 -- the opposite behavior; and
 * {@code ImageProcessingService.updateProteinRecent} used a third variant, individually
 * null-checking {@code thumb_md_key}/{@code thumb_sm_key} and silently skipping registration
 * for whichever was absent. None of the three ever validated that a reported size was a
 * sane positive number -- all three silently defaulted to 0.
 *
 * One rule now, used everywhere a caller reports "I finished, here's the file": a result
 * that claims success MUST carry a non-blank key, a non-blank content type (or an explicit,
 * caller-supplied default -- see {@link #require}'s {@code contentTypeDefault} parameter),
 * and a strictly positive size, or the whole request is rejected with 400 rather than
 * silently accepted with an incomplete/missing file. A validation failure here is a genuine
 * behavior change from the old silent-skip paths: it is intentional (see class javadoc
 * above) -- a "completed" job with a rejected result is left in its prior state (not marked
 * COMPLETED) rather than being recorded as done with nothing to show for it.
 */
public record RemoteFileResult(String key, String contentType, long sizeBytes) {

    /**
     * Extracts and strictly validates one file result from a raw JSON-decoded map.
     *
     * @param contentTypeField which field in {@code source} carries the content type, or
     *                         {@code null} when the caller never reports one at all and the
     *                         type is always fixed (e.g. ImageProcessingService's protein
     *                         thumbnails, which were always hardcoded to "image/png" rather
     *                         than read from the response) -- in that case
     *                         {@code contentTypeDefault} is used unconditionally.
     * @param contentTypeDefault used when the content-type field is missing/blank (or when
     *                           {@code contentTypeField} is null), instead of rejecting --
     *                           e.g. thumbnails have always defaulted to "image/png" when
     *                           the caller omits it, a deliberate, benign fallback worth
     *                           keeping distinct from "the key itself is missing," which is
     *                           never defaultable. Pass {@code null} (with a non-null
     *                           {@code contentTypeField}) to require the field outright
     *                           (e.g. exports, which have no sensible content-type default).
     * @throws ResponseStatusException(BAD_REQUEST) if the key is missing/blank, the content
     *         type is missing/blank with no default supplied, or the size is not a positive
     *         number.
     */
    public static RemoteFileResult require(Map<?, ?> source, String keyField, String contentTypeField,
            String sizeField, String contentTypeDefault) {
        String key = stringField(source, keyField);
        if (key == null || key.isBlank()) {
            throw badRequest(keyField + " is required and must be non-blank when the operation succeeded");
        }

        String contentType = contentTypeField == null ? null : stringField(source, contentTypeField);
        if (contentType == null || contentType.isBlank()) {
            if (contentTypeDefault == null) {
                throw badRequest(contentTypeField + " is required and must be non-blank when the operation succeeded");
            }
            contentType = contentTypeDefault;
        }

        long sizeBytes = longField(source, sizeField);
        if (sizeBytes <= 0) {
            throw badRequest(sizeField + " is required and must be a positive number when the operation succeeded");
        }

        return new RemoteFileResult(key, contentType, sizeBytes);
    }

    /**
     * Same as {@link #require}, but returns null instead of throwing when the key itself is
     * absent -- for an output that is legitimately allowed to not apply (there is currently
     * no such case among this codebase's callers, since every reported "success" is expected
     * to carry every one of its file outputs; kept as an explicit, separate entry point
     * rather than a boolean flag so a future genuinely-optional output doesn't have to
     * silently fall back to require()'s all-or-nothing behavior). Still enforces
     * completeness via {@link #require} for whichever key IS reported.
     */
    public static RemoteFileResult optional(Map<?, ?> source, String keyField, String contentTypeField,
            String sizeField, String contentTypeDefault) {
        String key = stringField(source, keyField);
        if (key == null || key.isBlank()) {
            return null;
        }
        return require(source, keyField, contentTypeField, sizeField, contentTypeDefault);
    }

    private static String stringField(Map<?, ?> source, String field) {
        Object value = source.get(field);
        return value instanceof String s ? s : null;
    }

    private static long longField(Map<?, ?> source, String field) {
        Object value = source.get(field);
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
