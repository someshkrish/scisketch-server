package com.scisketch.render.filter;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Lets a browser app hosted on a DIFFERENT site (e.g. the static client on Zoho Slate calling this
 * server directly instead of through the Vercel {@code /api} proxy) talk to the API with cookies.
 *
 * <p>Driven by {@code cors.allowed-origins} (env {@code CORS_ALLOWED_ORIGINS}, comma-separated exact
 * origins such as {@code https://app.example.com}). Empty (the default) means this filter does nothing
 * and behaviour is exactly as before.</p>
 *
 * <p>Deliberately NOT Spring's {@code CorsFilter}: that one answers 403 to every request that carries
 * an {@code Origin} header that is not allowed, which would break the Vercel proxy (it forwards the
 * browser's {@code Origin} on POSTs) and the browser extension. This filter only ever acts for an
 * origin on the allowlist and passes every other request through untouched, so a foreign origin still
 * gets no CORS approval and {@link CsrfHeaderFilter}'s reasoning (a cross-site forged request cannot
 * pass the pre-flight needed to set {@code X-Requested-With}) stays true. Wildcards are refused at
 * startup: with credentials on, the list must be exact.</p>
 */
@Component
public class AllowlistCorsFilter extends OncePerRequestFilter {
    private static final String ALLOWED_METHODS = "GET, POST, PUT, PATCH, DELETE, OPTIONS";
    private static final String DEFAULT_ALLOWED_HEADERS = "Content-Type, X-Requested-With, Accept";
    private static final String EXPOSED_HEADERS = "Content-Disposition, Content-Length, ETag, Location";
    private static final String MAX_AGE_SECONDS = "3600";

    private final Set<String> allowedOrigins;

    public AllowlistCorsFilter(@Value("${cors.allowed-origins:}") String allowedOrigins) {
        this.allowedOrigins = parse(allowedOrigins);
    }

    static Set<String> parse(String raw) {
        Set<String> origins = Arrays.stream(raw.split(","))
                .map(String::trim)
                .map(origin -> origin.endsWith("/") ? origin.substring(0, origin.length() - 1) : origin)
                .filter(origin -> !origin.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        for (String origin : origins) {
            if (origin.contains("*") || !origin.matches("^https?://[^/]+$")) {
                throw new IllegalStateException("cors.allowed-origins must be exact origins like https://app.example.com (no wildcard, no path): " + origin);
            }
        }
        return origins;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        if (origin == null || !allowedOrigins.contains(origin)) {
            chain.doFilter(request, response);
            return;
        }

        response.addHeader("Vary", "Origin");
        response.setHeader("Access-Control-Allow-Origin", origin);
        response.setHeader("Access-Control-Allow-Credentials", "true");
        response.setHeader("Access-Control-Expose-Headers", EXPOSED_HEADERS);

        boolean preflight = "OPTIONS".equalsIgnoreCase(request.getMethod())
                && request.getHeader("Access-Control-Request-Method") != null;
        if (preflight) {
            String requested = request.getHeader("Access-Control-Request-Headers");
            response.addHeader("Vary", "Access-Control-Request-Method");
            response.addHeader("Vary", "Access-Control-Request-Headers");
            response.setHeader("Access-Control-Allow-Methods", ALLOWED_METHODS);
            response.setHeader("Access-Control-Allow-Headers", requested != null && !requested.isBlank() ? requested : DEFAULT_ALLOWED_HEADERS);
            response.setHeader("Access-Control-Max-Age", MAX_AGE_SECONDS);
            response.setStatus(HttpServletResponse.SC_NO_CONTENT);
            return;
        }
        chain.doFilter(request, response);
    }
}
