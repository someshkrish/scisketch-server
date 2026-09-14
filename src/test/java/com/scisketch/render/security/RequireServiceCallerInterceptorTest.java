package com.scisketch.render.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequireServiceCallerInterceptorTest {

    @RequireServiceCaller("scisketch-platform")
    static class AnnotatedController {
        public void handle() {
        }
    }

    static class UnannotatedController {
        public void handle() {
        }
    }

    private final RequireServiceCallerInterceptor interceptor = new RequireServiceCallerInterceptor();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private HandlerMethod handlerMethodFor(Class<?> controllerClass) throws NoSuchMethodException {
        Method method = controllerClass.getMethod("handle");
        return new HandlerMethod(newInstance(controllerClass), method);
    }

    private static Object newInstance(Class<?> clazz) {
        try {
            return clazz.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void authenticateAs(String caller) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, List.of(new SimpleGrantedAuthority("ROLE_INTERNAL"))));
    }

    @Test
    void allowsMatchingCaller() throws Exception {
        authenticateAs("scisketch-platform");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handlerMethodFor(AnnotatedController.class));

        assertTrue(allowed);
    }

    @Test
    void rejectsMismatchedCaller() throws Exception {
        authenticateAs("some-other-service");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handlerMethodFor(AnnotatedController.class));

        assertFalse(allowed);
        assertTrue(response.getStatus() == 403);
    }

    @Test
    void failsClosedWhenAnnotationIsMissing() throws Exception {
        authenticateAs("scisketch-platform");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handlerMethodFor(UnannotatedController.class));

        assertFalse(allowed, "a route with no @RequireServiceCaller must be rejected, not silently allowed");
        assertTrue(response.getStatus() == 403);
    }

    @Test
    void nonHandlerMethodTargetsPassThrough() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, new Object());

        assertTrue(allowed);
    }
}
