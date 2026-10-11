package com.scisketch.render.filter;

import com.scisketch.render.filter.access.GuestAccessResolver;
import com.scisketch.render.filter.access.GuestAccessResolver.AccessMode;
import com.scisketch.render.modal.ApiToken;
import com.scisketch.render.modal.ApiTokenAudit;
import com.scisketch.render.repository.ApiTokenAuditRepository;
import com.scisketch.render.security.apitoken.ApiTokenAuthentication;
import com.scisketch.render.security.apitoken.ApiTokenRateLimiter;
import com.scisketch.render.service.ApiTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * Authenticates {@code Authorization: Bearer sk_sci_...} requests (the MCP server) as the token's
 * owner, pinned to the token's org, with only the scopes the token carries. Runs before
 * {@link SecurityFilter}, which steps aside for any request this filter authenticated. Scope
 * enforcement itself happens later, in SecurityConfig's authorization manager
 * ({@code TokenScopeResolver}).
 *
 * <p>Requests authenticated here are flagged with {@link #AUTH_KIND_ATTR} so the cookie-based
 * CSRF header requirement is skipped: a bearer header cannot be attached by a cross-site form or
 * image, so CSRF does not apply to them.</p>
 */
@Component
public class ApiTokenAuthFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = Logger.getLogger(ApiTokenAuthFilter.class.getName());

    public static final String AUTH_KIND_ATTR = "scisketch.authKind";
    public static final String AUTH_KIND_API_TOKEN = "API_TOKEN";
    /** A handler may set this request attribute (a short string) to be appended to the audit row's path, e.g. the MCP tool called. */
    public static final String AUDIT_DETAIL_ATTR = "scisketch.audit.detail";

    private static final String BEARER_PREFIX = "Bearer ";

    private final ApiTokenService apiTokenService;
    private final ApiTokenRateLimiter rateLimiter;
    private final ApiTokenAuditRepository auditRepository;
    private final GuestAccessResolver guestAccessResolver;

    public ApiTokenAuthFilter(ApiTokenService apiTokenService,
            ApiTokenRateLimiter rateLimiter,
            ApiTokenAuditRepository auditRepository,
            GuestAccessResolver guestAccessResolver) {
        this.apiTokenService = apiTokenService;
        this.rateLimiter = rateLimiter;
        this.auditRepository = auditRepository;
        this.guestAccessResolver = guestAccessResolver;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        // Only our own token format; a different Bearer (or none) is left to the cookie path.
        String secret = extractSecret(request);
        return secret == null || guestAccessResolver.resolve(request) == AccessMode.PUBLIC;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        String secret = extractSecret(request);
        Optional<ApiToken> found = apiTokenService.authenticate(secret);
        if (found.isEmpty() || !apiTokenService.ownerStillInOrg(found.get())) {
            // One message for unknown / revoked / expired / left-the-org: don't tell a prober which.
            writeJson(response, HttpServletResponse.SC_UNAUTHORIZED,
                    "{\"error\":\"Unauthorized: invalid, expired or revoked API token.\"}");
            return;
        }
        ApiToken token = found.get();

        String path = request.getRequestURI();
        if (!rateLimiter.tryAcquire(token.getId(), request.getMethod(), path)) {
            response.setHeader("Retry-After", "30");
            writeJson(response, 429, "{\"error\":\"Rate limit exceeded for this API token. Slow down and retry.\"}");
            return;
        }

        String userId = token.getUser().getId();
        String ip = clientIp(request);
        SecurityContextHolder.getContext().setAuthentication(
                new ApiTokenAuthentication(userId, token.getId(), token.getName(), token.getScopeSet()));
        CurrentOrgContext.set(token.getOrg().getId());
        request.setAttribute(AUTH_KIND_ATTR, AUTH_KIND_API_TOKEN);

        try {
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            CurrentOrgContext.clear();
            CurrentJwtContext.clear();
            recordUse(token, userId, request, response, ip);
        }
    }

    /** Bookkeeping must never fail the request that triggered it. */
    private void recordUse(ApiToken token, String userId, HttpServletRequest request,
            HttpServletResponse response, String ip) {
        try {
            apiTokenService.touch(token, ip);
            Object detail = request.getAttribute(AUDIT_DETAIL_ATTR);
            String path = detail instanceof String d && !d.isBlank()
                    ? request.getRequestURI() + " [" + d + "]"
                    : request.getRequestURI();
            auditRepository.save(new ApiTokenAudit(token.getId(), userId, request.getMethod(),
                    path, response.getStatus(), ip));
        } catch (Exception e) {
            LOGGER.warning("Failed to record API token use: " + e.getMessage());
        }
    }

    /** Returns the secret only for a well-formed {@code Bearer sk_sci_...} header, else null. */
    static String extractSecret(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String value = header.substring(BEARER_PREFIX.length()).trim();
        return value.startsWith(ApiTokenService.SECRET_PREFIX) ? value : null;
    }

    private static String clientIp(HttpServletRequest request) {
        // Behind Caddy/Cloudflare the real peer arrives in a forwarded header; the first hop is
        // informational only (audit/last-used label) and never used for any access decision.
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = (forwarded != null && !forwarded.isBlank())
                ? forwarded.split(",")[0].trim()
                : request.getRemoteAddr();
        return ip != null && ip.length() > 64 ? ip.substring(0, 64) : ip;
    }

    private static void writeJson(HttpServletResponse response, int status, String body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write(body);
    }
}
