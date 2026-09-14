package com.scisketch.render.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.logging.Logger;

/**
 * Enforces {@link RequireServiceCaller}: the caller identity {@link
 * com.scisketch.render.filter.InternalAuthFilter} already verified must match the specific
 * service a route declares it expects.
 *
 * <p>Runs as a {@code HandlerInterceptor} (after Spring Security's filter chain has already
 * granted {@code ROLE_INTERNAL} access based on a validly signed token), so this is authorization
 * -- which internal service is allowed to call this specific route -- not authentication, which
 * the filter already did.</p>
 */
@Component
public class RequireServiceCallerInterceptor implements HandlerInterceptor {
    private static final Logger LOGGER = Logger.getLogger(RequireServiceCallerInterceptor.class.getName());

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        RequireServiceCaller annotation = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getMethod(), RequireServiceCaller.class);
        if (annotation == null) {
            annotation = AnnotatedElementUtils.findMergedAnnotation(
                    handlerMethod.getBeanType(), RequireServiceCaller.class);
        }
        if (annotation == null) {
            // Fail closed: every /internal/** handler must explicitly declare its expected
            // caller so a new endpoint can't accidentally skip this check.
            LOGGER.warning("Internal route " + request.getRequestURI()
                    + " has no @RequireServiceCaller declared; rejecting.");
            reject(response, "Internal route is not configured with an expected caller.");
            return false;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String actualCaller = authentication != null ? authentication.getName() : null;
        if (!annotation.value().equals(actualCaller)) {
            LOGGER.warning("Internal route " + request.getRequestURI() + " expected caller '"
                    + annotation.value() + "' but the verified token was issued by '" + actualCaller + "'");
            reject(response, "Unexpected internal caller.");
            return false;
        }

        return true;
    }

    private static void reject(HttpServletResponse response, String message) throws java.io.IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
