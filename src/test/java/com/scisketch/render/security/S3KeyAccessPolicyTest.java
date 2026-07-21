package com.scisketch.render.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Pure unit tests (no Spring context) proving the write-time key guard blocks traversal.
 * Read-side ownership is now enforced via FileService.requireOwned (see FileServiceTest),
 * not by parsing the key itself.
 */
class S3KeyAccessPolicyTest {

    private final S3KeyAccessPolicy policy = new S3KeyAccessPolicy();

    @Test
    void allowsOrdinaryKeys() {
        assertDoesNotThrow(() -> policy.validateKey("sketches/user-1/s-1/scenegraph.json"));
        assertDoesNotThrow(() -> policy.validateKey("datasets/user-1/p-1/data.json"));
        assertDoesNotThrow(() -> policy.validateKey("original/123_snap.png"));
    }

    @Test
    void rejectsPathTraversalAndAbsoluteKeys() {
        assertThrows(ResponseStatusException.class,
                () -> policy.validateKey("sketches/user-1/../user-2/scenegraph.json"));
        assertThrows(ResponseStatusException.class,
                () -> policy.validateKey("/etc/passwd"));
        assertThrows(ResponseStatusException.class,
                () -> policy.validateKey("..\\..\\secret"));
        assertThrows(ResponseStatusException.class,
                () -> policy.validateKey(""));
        assertThrows(ResponseStatusException.class,
                () -> policy.validateKey(null));
    }
}
