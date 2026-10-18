package com.scisketch.render.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * CSRF protection for the cookie-authenticated SPA.
 *
 * <p>Because the session JWT lives in a cookie the browser attaches automatically, a cross-site
 * form/image request would otherwise be able to drive state-changing calls. This filter requires a
 * custom {@code X-Requested-With} header on every mutating request (POST/PUT/PATCH/DELETE). Browsers
 * forbid setting custom headers on simple cross-origin requests, and any request that could set one
 * triggers a CORS pre-flight that our server does not approve for foreign origins — so a forged
 * cross-site request cannot supply this header. Combined with the {@code SameSite} cookie attribute
 * this is defence-in-depth against CSRF.</p>
 *
 * <p>Public auth entry points (login/logout/oauth) and internal service routes are exempt: the
 * former must work as top-level navigations, the latter authenticate with their own shared-secret
 * header and never carry the session cookie.</p>
 */
@Component
public class CsrfHeaderFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = Logger.getLogger(CsrfHeaderFilter.class.getName());

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final String REQUIRED_HEADER = "X-Requested-With";

    private static final List<String> EXEMPT_PREFIXES = List.of(
            "/accounts/v1/create",
            "/auth/v1/login",
            "/auth/v1/logout",
            "/auth/v1/providers",
            "/auth/v1/oauth/",
            // OAuth machine endpoints: no cookie in play (code + PKCE verifier / refresh token prove the caller).
            // The consent calls under /oauth/v1/ are NOT exempt: they use the session cookie.
            "/oauth/token",
            "/oauth/register",
            "/oauth/revoke",
            "/internal/",
            "/health",
            "/actuator/",
            "/error");

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return true;
        }
        // Bearer API tokens can't be attached by a cross-site form/image, so CSRF doesn't apply.
        if (ApiTokenAuthFilter.AUTH_KIND_API_TOKEN.equals(request.getAttribute(ApiTokenAuthFilter.AUTH_KIND_ATTR))) {
            return true;
        }
        String path = request.getRequestURI();
        return EXEMPT_PREFIXES.stream().anyMatch(path::startsWith);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        if (request.getHeader(REQUIRED_HEADER) == null) {
            LOGGER.warning("Blocked possible CSRF: missing " + REQUIRED_HEADER
                    + " on " + request.getMethod() + " " + request.getRequestURI());
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Forbidden: missing " + REQUIRED_HEADER + " header.\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
