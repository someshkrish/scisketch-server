package com.scisketch.render.filter;

import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.UsersRepository;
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
            "/auth/v1/logout",
            "/auth/v1/providers",
            "/auth/v1/oauth/",
            "/internal/",
            "/sketch/v1/exports/download/",
            "/health",
            "/actuator/",
            "/error");

    private final JwtDecoder jwtDecoder;
    private final UsersRepository usersRepository;
    private final OrgStaffRepository orgStaffRepository;

    public SecurityFilter(JwtDecoder jwtDecoder, UsersRepository usersRepository, OrgStaffRepository orgStaffRepository) {
        this.jwtDecoder = jwtDecoder;
        this.usersRepository = usersRepository;
        this.orgStaffRepository = orgStaffRepository;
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
        try {
            String token = extractJwtFromCookies(request);
            if (token != null) {
                Jwt jwt = jwtDecoder.decode(token);
                String userId = jwt.getClaim("userId");
                Integer tokenSessionVersion = readSessionVersion(jwt);
                Users user = usersRepository.findById(userId)
                        .orElseThrow(() -> new JwtException("User not found"));

                if (!user.getSessionVersion().equals(tokenSessionVersion)) {
                    throw new JwtException("Session has been revoked");
                }

                UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                        userId,
                        null,
                        authoritiesFor(user, jwt));
                authentication.setDetails(jwt.getClaims());
                SecurityContextHolder.getContext().setAuthentication(authentication);
                filterChain.doFilter(request, response);
            } else {
                writeUnauthorized(response, "Unauthorized: No token provided.");
            }
        } catch (JwtException e) {
            LOGGER.warning("JWT validation failed: " + e.getMessage());
            writeUnauthorized(response, "Unauthorized: Invalid or expired token.");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * ROLE_USER always; ROLE_ADMIN iff the caller has an OrgStaff row for their
     * currently active org — replaces the old platform-wide UserRole.ADMIN.
     * Staff status is scoped to one org, resolved against activeOrgId (the JWT
     * claim if present, else the user's lastActiveOrgId for tokens issued before
     * that claim existed), not global. SecurityConfig's `.hasRole("ADMIN")` rule
     * needs no change since the authority name is unchanged.
     */
    private List<SimpleGrantedAuthority> authoritiesFor(Users user, Jwt jwt) {
        String activeOrgId = jwt.getClaimAsString("activeOrgId");
        if (activeOrgId == null && user.getLastActiveOrg() != null) {
            activeOrgId = user.getLastActiveOrg().getId();
        }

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
