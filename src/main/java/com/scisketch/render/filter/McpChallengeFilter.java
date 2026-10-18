package com.scisketch.render.filter;

import com.scisketch.render.security.oauth.OAuthProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Adds {@code WWW-Authenticate: Bearer resource_metadata="..."} to every 401 from {@code /mcp}.
 * That header is how an app (claude.ai, ChatGPT, Claude Code) discovers it must sign the user in
 * through OAuth; without it the 401 is just a dead end. Runs first so it wraps the auth filters
 * that write the 401, whichever of them does.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class McpChallengeFilter extends OncePerRequestFilter {
    private final OAuthProperties props;

    public McpChallengeFilter(OAuthProperties props) {
        this.props = props;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/mcp");
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
            @NonNull FilterChain chain) throws ServletException, IOException {
        String challenge = "Bearer resource_metadata=\"" + props.resourceMetadataUrl() + "\"";
        chain.doFilter(request, new HttpServletResponseWrapper(response) {
            @Override
            public void setStatus(int sc) {
                challenge(sc);
                super.setStatus(sc);
            }

            @Override
            public void sendError(int sc) throws IOException {
                challenge(sc);
                super.sendError(sc);
            }

            @Override
            public void sendError(int sc, String msg) throws IOException {
                challenge(sc);
                super.sendError(sc, msg);
            }

            private void challenge(int sc) {
                if (sc == HttpServletResponse.SC_UNAUTHORIZED && !containsHeader("WWW-Authenticate")) {
                    setHeader("WWW-Authenticate", challenge);
                }
            }
        });
    }
}
