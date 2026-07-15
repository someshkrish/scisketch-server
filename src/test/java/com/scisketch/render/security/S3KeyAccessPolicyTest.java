package com.scisketch.render.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.springframework.http.HttpStatus;

/**
 * Pure unit tests (no Spring context) proving the S3 key access policy blocks IDOR and traversal.
 */
class S3KeyAccessPolicyTest {

    private final S3KeyAccessPolicy policy = new S3KeyAccessPolicy();

    @Test
    void allowsOwnUserScopedKey() {
        assertDoesNotThrow(() -> policy.assertReadable("user-1", "sketches/user-1/s-1/scenegraph.json"));
        assertDoesNotThrow(() -> policy.assertReadable("user-1", "datasets/user-1/p-1/data.json"));
        assertDoesNotThrow(() -> policy.assertReadable("user-1", "exports/user-1/s-1/job-1/out.pdf"));
    }

    @Test
    void deniesCrossTenantUserScopedKey() {
        // The classic IDOR: user-1 tries to read user-2's private objects.
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> policy.assertReadable("user-1", "sketches/user-2/s-1/scenegraph.json"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());

        assertThrows(ResponseStatusException.class,
                () -> policy.assertReadable("user-1", "datasets/user-2/p-1/data.json"));
        assertThrows(ResponseStatusException.class,
                () -> policy.assertReadable("user-1", "exports/user-2/s/job/out.pdf"));
    }

    @Test
    void allowsSharedDerivedAssets() {
        // Protein renders / thumbnails / sub-datasets are not user-private and remain readable.
        assertDoesNotThrow(() -> policy.assertReadable("user-1", "original/123_snap.png"));
        assertDoesNotThrow(() -> policy.assertReadable("user-1", "thumbnails/abc.png"));
        assertDoesNotThrow(() -> policy.assertReadable("user-1", "icons/abc.png"));
        assertDoesNotThrow(() -> policy.assertReadable("user-1", "sub_datasets/sub_x.json"));
    }

    @Test
    void rejectsPathTraversalAndAbsoluteKeys() {
        assertThrows(ResponseStatusException.class,
                () -> policy.assertReadable("user-1", "sketches/user-1/../user-2/scenegraph.json"));
        assertThrows(ResponseStatusException.class,
                () -> policy.assertReadable("user-1", "/etc/passwd"));
        assertThrows(ResponseStatusException.class,
                () -> policy.assertReadable("user-1", "..\\..\\secret"));
        assertThrows(ResponseStatusException.class,
                () -> policy.assertReadable("user-1", ""));
    }
}
