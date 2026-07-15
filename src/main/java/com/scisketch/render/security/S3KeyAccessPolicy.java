package com.scisketch.render.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

/**
 * Central authorisation rule for the server-mediated S3/MinIO read endpoints.
 *
 * <p>The generic download endpoints accept an object key and stream it back. Without a guard, any
 * authenticated user could read another tenant's private objects by guessing/altering the key
 * (an IDOR). This policy:</p>
 * <ul>
 *   <li>rejects path-traversal / absolute keys outright ({@code 400});</li>
 *   <li>for user-scoped prefixes ({@code sketches/}, {@code datasets/}, {@code exports/}) requires the
 *       {@code {prefix}/{userId}/...} segment to match the caller ({@code 403} otherwise);</li>
 *   <li>allows shared, non-user-private derived assets (protein renders, thumbnails, sub-datasets).</li>
 * </ul>
 */
@Component
public class S3KeyAccessPolicy {

    /** Prefixes whose second path segment is the owning user id. */
    private static final Set<String> USER_SCOPED_PREFIXES = Set.of("sketches/", "datasets/", "exports/");

    /** Validates a key for safety and rejects cross-tenant access to user-scoped objects. */
    public void assertReadable(String userId, String key) {
        validateKey(key);

        for (String prefix : USER_SCOPED_PREFIXES) {
            if (key.startsWith(prefix)) {
                String rest = key.substring(prefix.length());
                int slash = rest.indexOf('/');
                String owner = slash >= 0 ? rest.substring(0, slash) : rest;
                if (userId == null || !owner.equals(userId)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
                }
                return;
            }
        }
        // Non user-scoped prefix (shared/derived asset) — already validated as traversal-free.
    }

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
