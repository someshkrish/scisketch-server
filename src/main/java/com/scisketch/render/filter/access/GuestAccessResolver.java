package com.scisketch.render.filter.access;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Single source of truth for "does this request need to be authenticated" -- resolves the Spring
 * MVC handler method behind a request and reads {@link PublicEndpoint}/{@link GuestAccessible}
 * off it (method first, then the controller class). Both {@link com.scisketch.render.filter.SecurityFilter}
 * (which decides whether to attempt/require JWT auth) and {@code SecurityConfig}'s authorization
 * manager (which decides whether Spring Security's own {@code anyRequest().authenticated()}
 * fallback applies) call this SAME resolver, so the two layers can never drift out of sync again --
 * annotating an endpoint is now the only thing that needs to change to make it public/guest-accessible.
 *
 * The only paths this resolver can't classify by annotation are the handful with no real Spring
 * MVC handler method at all -- Actuator's auto-registered endpoints and Boot's built-in error
 * controller -- which fall back to {@link #NON_HANDLER_PUBLIC_PREFIXES}. That list is deliberately
 * tiny and only ever needs to change for genuinely new framework/ops paths, never for app endpoints.
 */
@Component
public class GuestAccessResolver {

    private static final Logger LOGGER = Logger.getLogger(GuestAccessResolver.class.getName());

    /** Framework/ops paths not owned by our own controllers -- Actuator's auto-registered
     * endpoints (a different HandlerMapping entirely, so {@link #resolveHandlerMethod} never
     * finds them) and Boot's built-in {@code BasicErrorController} (which, unlike Actuator, IS
     * picked up by {@link RequestMappingHandlerMapping} in some configurations, so this check
     * runs unconditionally rather than only as a null-handler fallback -- we can't annotate a
     * framework class we don't own). Every path we DO own goes through the annotation, not this
     * list -- see {@link com.scisketch.render.controller.HealthController} for the pattern. */
    private static final List<String> FRAMEWORK_PUBLIC_PREFIXES = List.of(
            "/actuator/",
            "/error");

    public enum AccessMode {
        PUBLIC,
        GUEST_ACCESSIBLE,
        AUTH_REQUIRED
    }

    private final RequestMappingHandlerMapping handlerMapping;

    public GuestAccessResolver(RequestMappingHandlerMapping requestMappingHandlerMapping) {
        this.handlerMapping = requestMappingHandlerMapping;
    }

    public AccessMode resolve(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (FRAMEWORK_PUBLIC_PREFIXES.stream().anyMatch(path::startsWith)) {
            return AccessMode.PUBLIC;
        }

        HandlerMethod handlerMethod = resolveHandlerMethod(request);
        if (handlerMethod == null) {
            // No MVC handler at all for this path (a genuinely unmapped route, or a framework
            // path served by a different HandlerMapping) -- fail closed rather than default open.
            return AccessMode.AUTH_REQUIRED;
        }

        if (hasAnnotation(handlerMethod, PublicEndpoint.class)) {
            return AccessMode.PUBLIC;
        }
        if (hasAnnotation(handlerMethod, GuestAccessible.class)) {
            return AccessMode.GUEST_ACCESSIBLE;
        }
        return AccessMode.AUTH_REQUIRED;
    }

    private boolean hasAnnotation(HandlerMethod handlerMethod, Class<? extends java.lang.annotation.Annotation> type) {
        return AnnotatedElementUtils.hasAnnotation(handlerMethod.getMethod(), type)
                || AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), type);
    }

    /** Returns null for a request with no matching Spring MVC handler (framework/ops paths, or a
     * genuinely unmapped path -- either way, "no handler" fails closed via {@link #resolve}). */
    private HandlerMethod resolveHandlerMethod(HttpServletRequest request) {
        try {
            HandlerExecutionChain chain = handlerMapping.getHandler(request);
            if (chain != null && chain.getHandler() instanceof HandlerMethod handlerMethod) {
                return handlerMethod;
            }
        } catch (Exception e) {
            LOGGER.log(Level.FINE, "No MVC handler resolved for " + request.getRequestURI(), e);
        }
        return null;
    }
}
