package com.scisketch.render.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Write-time safety guard for S3 object keys.
 *
 * <p>Read-side ownership checks used to live here too (parsing a {@code {prefix}/{userId}/...}
 * key to guess an owner), but every stored object is now tracked in the {@code files} table with
 * a real {@code user_id}/{@code is_public} — see {@code FileService.requireOwned}. This class is
 * left with just the traversal guard, applied once at write time by {@code FileService}.</p>
 */
@Component
public class S3KeyAccessPolicy {

    /** Rejects blank keys, absolute keys, backslashes and any {@code ..} traversal segment. */
    public void validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Key is required");
        }
        if (key.startsWith("/") || key.contains("\\") || key.contains("..")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid key");
        }
    }
}
