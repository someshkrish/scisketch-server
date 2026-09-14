package com.scisketch.render.filter;

import com.scisketch.render.security.ServiceIdentityTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.logging.Logger;

/**
 * Authenticates every {@code /internal/**} request against the signed service-identity token
 * (see {@link ServiceIdentityTokenService}) sent as {@code x-internal-service-token}.
 *
 * <p>This filter only authenticates -- it verifies the token was signed with the platform's
 * secret and hasn't expired, then grants {@code ROLE_INTERNAL} with the verified caller name as
 * the principal. It does NOT decide whether that caller is allowed to call this particular route;
 * that per-route check is {@link com.scisketch.render.security.RequireServiceCallerInterceptor}'s
 * job, running downstream once Spring Security has granted access based on the role this filter
 * sets.</p>
 */
@Component
public class InternalAuthFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = Logger.getLogger(InternalAuthFilter.class.getName());
    private static final String INTERNAL_PREFIX = "/internal/";
    private static final String SERVICE_TOKEN_HEADER = "x-internal-service-token";

    // Health/liveness probes must stay reachable without the shared secret.
    private static final List<String> OPEN_INTERNAL_PATHS = List.of(
            "/internal/health");

    private final ServiceIdentityTokenService tokenService;

    @Value("${platform.platform-service.secret}")
    private String platformServiceSecret;

    public InternalAuthFilter(ServiceIdentityTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith(INTERNAL_PREFIX)
                || OPEN_INTERNAL_PATHS.stream().anyMatch(path::startsWith);
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        String token = request.getHeader(SERVICE_TOKEN_HEADER);
        String caller;
        try {
            caller = tokenService.verify(token, platformServiceSecret);
        } catch (SecurityException e) {
            LOGGER.warning("Rejected unauthenticated internal request to " + request.getRequestURI()
                    + ": " + e.getMessage());
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Unauthorized: invalid internal service token.\"}");
            return;
        }

        // Give downstream controllers an authenticated principal so @AuthenticationPrincipal
        // wiring and any authorizeHttpRequests().authenticated() rules behave consistently --
        // the principal is now the verified caller name, not a fixed "internal-service" string,
        // so RequireServiceCallerInterceptor can compare it against a route's declared expectation.
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                caller,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_INTERNAL")));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
