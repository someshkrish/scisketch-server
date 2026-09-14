package com.scisketch.render.filter;

import com.scisketch.render.modal.UserSessionState;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.UserSessionStateRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.RevokedTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.logging.Logger;

@Component
public class SecurityFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = Logger.getLogger(SecurityFilter.class.getName());

    private static final List<String> EXCLUDED_URLS = List.of(
            "/accounts/v1/create",
            "/auth/v1/login",
            "/auth/v1/providers",
            "/auth/v1/oauth/",
            "/internal/",
            "/sketch/v1/exports/download/",
            "/health",
            "/actuator/",
            "/error");

    /**
     * Paths that must succeed whether or not a valid session is presented (a
     * stale/expired/missing cookie must still let the action complete), but --
     * unlike {@link #EXCLUDED_URLS} -- still get a real authentication attempt
     * when a usable token IS presented. Logout is the only member: it needs
     * the real {@code userId} to bump that user's {@code sessionVersion} (see
     * {@code AuthService.logout}) whenever it legitimately can, but must never
     * itself require a valid session -- clearing an already-broken cookie has
     * to work regardless. Previously in EXCLUDED_URLS, which meant this filter
     * never ran at all for it and {@code @AuthenticationPrincipal} was always
     * null -- logout only ever cleared the cookie client-side, the token
     * itself stayed fully valid server-side until its natural expiry.
     */
    private static final List<String> SOFT_AUTH_URLS = List.of(
            "/auth/v1/logout");

    private final JwtDecoder jwtDecoder;
    private final UsersRepository usersRepository;
    private final OrgStaffRepository orgStaffRepository;
    private final RevokedTokenService revokedTokenService;
    private final UserSessionStateRepository userSessionStateRepository;

    public SecurityFilter(JwtDecoder jwtDecoder, UsersRepository usersRepository, OrgStaffRepository orgStaffRepository,
            RevokedTokenService revokedTokenService, UserSessionStateRepository userSessionStateRepository) {
        this.jwtDecoder = jwtDecoder;
        this.usersRepository = usersRepository;
        this.orgStaffRepository = orgStaffRepository;
        this.revokedTokenService = revokedTokenService;
        this.userSessionStateRepository = userSessionStateRepository;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) throws ServletException {
        String path = request.getRequestURI();
        LOGGER.info("Request Path: " + path);
        return EXCLUDED_URLS.stream().anyMatch(path::startsWith);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain)
            throws ServletException, IOException {
        boolean softAuth = isSoftAuthPath(request.getRequestURI());
        try {
            String token = extractJwtFromCookies(request);
            if (token != null) {
                try {
                    authenticate(token);
                } catch (JwtException e) {
                    LOGGER.warning("JWT validation failed: " + e.getMessage());
                    if (!softAuth) {
                        writeUnauthorized(response, "Unauthorized: Invalid or expired token.");
                        return;
                    }
                    // Soft-auth path: proceed unauthenticated, same as if no
                    // token had been presented at all -- the controller's own
                    // null-userId handling takes it from here.
                }
            } else if (!softAuth) {
                writeUnauthorized(response, "Unauthorized: No token provided.");
                return;
            }
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
            CurrentOrgContext.clear();
            CurrentJwtContext.clear();
        }
    }

    private boolean isSoftAuthPath(String path) {
        return SOFT_AUTH_URLS.stream().anyMatch(path::startsWith);
    }

    /** Decodes and validates {@code token}, then populates SecurityContext /
     * CurrentOrgContext / CurrentJwtContext for the rest of the request.
     * Throws {@link JwtException} on any failure (missing/expired/malformed
     * token, unknown user, missing session state, a sessionVersion mismatch,
     * or a per-token revocation) -- the caller decides whether that's fatal
     * (reject) or ignorable (soft-auth paths, see {@link #SOFT_AUTH_URLS}). */
    private void authenticate(String token) {
        Jwt jwt = jwtDecoder.decode(token);
        String userId = jwt.getClaim("userId");
        Integer tokenSessionVersion = readSessionVersion(jwt);
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new JwtException("User not found"));
        // A missing row is a data-integrity bug (every user gets one at
        // signup, see AuthService.createSessionStateFor), not an expected
        // state -- fail closed rather than default to a permissive value.
        UserSessionState sessionState = userSessionStateRepository.findById(userId)
                .orElseThrow(() -> new JwtException("Session state not found"));

        if (!sessionState.getSessionVersion().equals(tokenSessionVersion)) {
            throw new JwtException("Session has been revoked");
        }
        // Per-token revocation (e.g. superseded by a workspace switch) -- distinct
        // from the sessionVersion check above, which only catches a full logout.
        // See RevokedTokenService's doc for why these are two separate mechanisms.
        if (revokedTokenService.isRevoked(jwt.getId())) {
            throw new JwtException("Session has been revoked");
        }

        String activeOrgId = resolveActiveOrgId(user, jwt);

        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                userId,
                null,
                authoritiesFor(user, activeOrgId));
        authentication.setDetails(jwt.getClaims());
        SecurityContextHolder.getContext().setAuthentication(authentication);
        CurrentOrgContext.set(activeOrgId);
        CurrentJwtContext.set(jwt.getId());
    }

    /** The JWT's {@code activeOrgId} claim if present, else the user's
     * {@code lastActiveOrgId} for tokens issued before that claim existed.
     * Single resolution per request -- feeds both {@link #authoritiesFor} and
     * {@link CurrentOrgContext}, so the two can never disagree mid-request. */
    private String resolveActiveOrgId(Users user, Jwt jwt) {
        String activeOrgId = jwt.getClaimAsString("activeOrgId");
        if (activeOrgId == null && user.getLastActiveOrg() != null) {
            activeOrgId = user.getLastActiveOrg().getId();
        }
        return activeOrgId;
    }

    /**
     * ROLE_USER always; ROLE_ADMIN iff the caller has an OrgStaff row for their
     * currently active org — replaces the old platform-wide UserRole.ADMIN.
     * Staff status is scoped to one org, not global. SecurityConfig's
     * `.hasRole("ADMIN")` rule needs no change since the authority name is
     * unchanged.
     */
    private List<SimpleGrantedAuthority> authoritiesFor(Users user, String activeOrgId) {
        List<SimpleGrantedAuthority> authorities = new java.util.ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_USER"));
        if (activeOrgId != null && orgStaffRepository.existsByOrg_IdAndUser_Id(activeOrgId, user.getId())) {
            authorities.add(new SimpleGrantedAuthority("ROLE_ADMIN"));
        }
        return authorities;
    }

    private Integer readSessionVersion(Jwt jwt) {
        Object rawValue = jwt.getClaims().get("sessionVersion");
        if (rawValue instanceof Number number) {
            return number.intValue();
        }
        throw new JwtException("Invalid session version");
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }

    private String extractJwtFromCookies(HttpServletRequest request) {
        if (request.getCookies() == null)
            return null;

        for (Cookie cookie : request.getCookies()) {
            if ("jwt_token".equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
