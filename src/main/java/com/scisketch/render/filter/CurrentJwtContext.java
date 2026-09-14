package com.scisketch.render.filter;

/**
 * Request-scoped holder for the caller's current JWT id ({@code jti} claim),
 * set once by {@link SecurityFilter} and cleared at the end of every request
 * -- same lifecycle and same ThreadLocal-safety reasoning as
 * {@link CurrentOrgContext}; see that class's doc.
 *
 * The one consumer today is {@code AuthService.switchActiveOrg}: it revokes
 * the token presented in THAT request (via {@code RevokedTokenService}) right
 * before minting the replacement, so the old one stops working immediately
 * instead of idling until its natural expiry.
 */
public final class CurrentJwtContext {
    private static final ThreadLocal<String> JTI = new ThreadLocal<>();

    private CurrentJwtContext() {
    }

    public static void set(String jti) {
        JTI.set(jti);
    }

    /** Null for a token minted before the {@code jti} claim existed. */
    public static String get() {
        return JTI.get();
    }

    public static void clear() {
        JTI.remove();
    }
}
