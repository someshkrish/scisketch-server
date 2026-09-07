package com.scisketch.render.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit tests for the shared file-result extractor that replaced three independently
 * inconsistent parsers (see the class javadoc on RemoteFileResult for exactly which ones and
 * how they disagreed).
 */
class RemoteFileResultTest {

    @Test
    void requiresPresentKeyContentTypeAndPositiveSize() {
        Map<String, Object> source = Map.of("key", "exports/job-1/x.pdf", "contentType", "application/pdf", "size", 100);
        RemoteFileResult result = RemoteFileResult.require(source, "key", "contentType", "size", null);
        assertEquals("exports/job-1/x.pdf", result.key());
        assertEquals("application/pdf", result.contentType());
        assertEquals(100, result.sizeBytes());
    }

    @Test
    void missingKeyIsRejected() {
        Map<String, Object> source = Map.of("contentType", "application/pdf", "size", 100);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> RemoteFileResult.require(source, "key", "contentType", "size", null));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void blankKeyIsRejected() {
        Map<String, Object> source = Map.of("key", "   ", "contentType", "application/pdf", "size", 100);
        assertThrows(ResponseStatusException.class,
                () -> RemoteFileResult.require(source, "key", "contentType", "size", null));
    }

    @Test
    void missingContentTypeWithNoDefaultIsRejected() {
        Map<String, Object> source = Map.of("key", "x", "size", 100);
        assertThrows(ResponseStatusException.class,
                () -> RemoteFileResult.require(source, "key", "contentType", "size", null));
    }

    @Test
    void missingContentTypeFallsBackToSuppliedDefault() {
        Map<String, Object> source = Map.of("key", "sketches/u/s/thumbnail.png", "size", 100);
        RemoteFileResult result = RemoteFileResult.require(source, "key", "contentType", "size", "image/png");
        assertEquals("image/png", result.contentType());
    }

    @Test
    void nullContentTypeFieldAlwaysUsesFixedDefault() {
        // ImageProcessingService's case: the response never carries a content-type field at
        // all, it's always hardcoded -- contentTypeField=null skips lookup entirely.
        Map<String, Object> source = Map.of("thumb_md_key", "thumbnails/x.png", "thumb_md_size", 512,
                "contentType", "this-should-be-ignored");
        RemoteFileResult result = RemoteFileResult.require(source, "thumb_md_key", null, "thumb_md_size", "image/png");
        assertEquals("image/png", result.contentType());
    }

    @Test
    void zeroSizeIsRejected() {
        Map<String, Object> source = Map.of("key", "x", "contentType", "image/png", "size", 0);
        assertThrows(ResponseStatusException.class,
                () -> RemoteFileResult.require(source, "key", "contentType", "size", null));
    }

    @Test
    void missingOrWrongTypeSizeIsRejected() {
        Map<String, Object> missing = Map.of("key", "x", "contentType", "image/png");
        assertThrows(ResponseStatusException.class,
                () -> RemoteFileResult.require(missing, "key", "contentType", "size", null));

        Map<String, Object> wrongType = Map.of("key", "x", "contentType", "image/png", "size", "not-a-number");
        assertThrows(ResponseStatusException.class,
                () -> RemoteFileResult.require(wrongType, "key", "contentType", "size", null));
    }

    @Test
    void optionalReturnsNullWhenKeyAbsentInsteadOfThrowing() {
        Map<String, Object> source = Map.of();
        assertNull(RemoteFileResult.optional(source, "key", "contentType", "size", null));
    }

    @Test
    void optionalStillEnforcesCompletenessWhenKeyIsPresent() {
        Map<String, Object> source = Map.of("key", "x"); // present key, but no size/contentType
        assertThrows(ResponseStatusException.class,
                () -> RemoteFileResult.optional(source, "key", "contentType", "size", null));
    }
}
