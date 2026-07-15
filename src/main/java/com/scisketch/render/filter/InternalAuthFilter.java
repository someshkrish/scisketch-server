package com.scisketch.render.filter;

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
 * Centralised authentication for internal service-to-service routes ({@code /internal/**}).
 *
 * <p>Rather than relying on each internal controller to manually re-check the shared secret
 * (which is easy to forget when adding a new endpoint), this filter validates the
 * {@code x-internal-callback-token} header once, for the whole {@code /internal/**} namespace.
 * A missing or mismatched token is rejected with {@code 401} before the request ever reaches a
 * controller.</p>
 */
@Component
public class InternalAuthFilter extends OncePerRequestFilter {
    private static final Logger LOGGER = Logger.getLogger(InternalAuthFilter.class.getName());
    private static final String INTERNAL_PREFIX = "/internal/";
    private static final String CALLBACK_TOKEN_HEADER = "x-internal-callback-token";

    // Health/liveness probes must stay reachable without the shared secret.
    private static final List<String> OPEN_INTERNAL_PATHS = List.of(
            "/internal/health");

    @Value("${export.callback.token}")
    private String callbackToken;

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
        String token = request.getHeader(CALLBACK_TOKEN_HEADER);

        if (callbackToken == null || callbackToken.isBlank()
                || token == null || !constantTimeEquals(token, callbackToken)) {
            LOGGER.warning("Rejected unauthenticated internal request: " + request.getRequestURI());
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Unauthorized: invalid internal token.\"}");
            return;
        }

        // Give downstream controllers an authenticated principal so @AuthenticationPrincipal
        // wiring and any authorizeHttpRequests().authenticated() rules behave consistently.
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                "internal-service",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_INTERNAL")));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** Length-constant comparison to avoid leaking the token via timing side-channels. */
    private static boolean constantTimeEquals(String a, String b) {
        byte[] aBytes = a.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] bBytes = b.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return java.security.MessageDigest.isEqual(aBytes, bBytes);
    }
}
