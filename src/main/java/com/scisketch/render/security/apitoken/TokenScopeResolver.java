package com.scisketch.render.security.apitoken;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;
import java.util.Optional;

/**
 * Decides whether an API-token request may reach its handler: the route must not be on the hard
 * deny list, the handler must carry {@link TokenScope}, and the token must hold that scope.
 * Same handler-lookup technique as {@code GuestAccessResolver}.
 */
@Component
public class TokenScopeResolver {

    /** Defence in depth on top of default-deny: never reachable with a token even if someone
     * annotates a handler under these prefixes by mistake. Token management itself lives under
     * /accounts/ so a token can never mint, list or revoke tokens. */
    static final List<String> HARD_DENY_PREFIXES = List.of(
            "/admin/",
            "/internal/",
            "/accounts/",
            "/cloud/",
            "/organizations/",
            "/oauth/");

    private final RequestMappingHandlerMapping handlerMapping;

    public TokenScopeResolver(RequestMappingHandlerMapping handlerMapping) {
        this.handlerMapping = handlerMapping;
    }

    public boolean isAllowed(HttpServletRequest request, ApiTokenAuthentication auth) {
        if (isHardDenied(request.getRequestURI())) {
            return false;
        }
        return requiredScope(request)
                .map(required -> ApiScope.satisfies(auth.getScopes(), required))
                .orElse(false);
    }

    static boolean isHardDenied(String path) {
        return HARD_DENY_PREFIXES.stream().anyMatch(path::startsWith);
    }

    public Optional<String> requiredScope(HttpServletRequest request) {
        HandlerMethod handler = resolveHandlerMethod(request);
        if (handler == null) {
            return Optional.empty();
        }
        TokenScope scope = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), TokenScope.class);
        if (scope == null) {
            scope = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), TokenScope.class);
        }
        return Optional.ofNullable(scope).map(TokenScope::value);
    }

    private HandlerMethod resolveHandlerMethod(HttpServletRequest request) {
        try {
            HandlerExecutionChain chain = handlerMapping.getHandler(request);
            if (chain != null && chain.getHandler() instanceof HandlerMethod handlerMethod) {
                return handlerMethod;
            }
        } catch (Exception e) {
            // No handler => fail closed (caller treats empty as "not allowed").
        }
        return null;
    }
}
