package com.scisketch.render.filter;

/**
 * Request-scoped holder for the caller's active org id, resolved once by
 * {@link SecurityFilter} (from the JWT's {@code activeOrgId} claim, falling
 * back to the user's {@code lastActiveOrgId}) and cleared at the end of every
 * request regardless of outcome -- see SecurityFilter's try/finally, the same
 * pattern already used there for {@code SecurityContextHolder.clearContext()}.
 *
 * A plain {@link ThreadLocal} is safe here specifically because Tomcat's
 * request-handling threads are synchronous per request: nothing may read this
 * after the filter's {@code finally} clears it, and nothing may read it
 * before the filter sets it (both enforced by EXCLUDED_URLS + this always
 * running before any controller). Do not carry a value across an
 * {@code @Async} boundary or a manually spawned thread -- it will see null
 * there, by design.
 */
public final class CurrentOrgContext {
    private static final ThreadLocal<String> ACTIVE_ORG_ID = new ThreadLocal<>();

    private CurrentOrgContext() {
    }

    public static void set(String orgId) {
        ACTIVE_ORG_ID.set(orgId);
    }

    /** Null if the caller has no active org (org-less legacy session, or the
     * JWT carried no claim and the user has no lastActiveOrg either). */
    public static String get() {
        return ACTIVE_ORG_ID.get();
    }

    public static void clear() {
        ACTIVE_ORG_ID.remove();
    }
}
