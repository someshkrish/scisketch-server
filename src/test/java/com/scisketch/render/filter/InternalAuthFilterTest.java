package com.scisketch.render.filter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import jakarta.servlet.http.HttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies the centralised internal-route guard: {@code /internal/**} is unreachable without a valid
 * shared-secret header, closing the "new endpoint forgot the manual check" gap.
 */
class InternalAuthFilterTest {

    private static final String SECRET = "a-strong-internal-callback-token-value";

    private InternalAuthFilter newFilter() {
        InternalAuthFilter filter = new InternalAuthFilter();
        ReflectionTestUtils.setField(filter, "callbackToken", SECRET);
        return filter;
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsInternalRequestWithoutToken() throws Exception {
        InternalAuthFilter filter = newFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/callbacks/exports");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, response.getStatus());
        assertNull(chain.getRequest(), "chain must not proceed on a rejected request");
    }

    @Test
    void rejectsInternalRequestWithWrongToken() throws Exception {
        InternalAuthFilter filter = newFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/callbacks/exports");
        request.addHeader("x-internal-callback-token", "wrong");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void allowsInternalRequestWithValidToken() throws Exception {
        InternalAuthFilter filter = newFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/callbacks/exports");
        request.addHeader("x-internal-callback-token", SECRET);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(HttpServletResponse.SC_OK, response.getStatus());
        assertNotNull(chain.getRequest(), "valid internal calls must reach the controller");
    }

    @Test
    void ignoresNonInternalPaths() throws Exception {
        InternalAuthFilter filter = newFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sketch/v1/list");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        // shouldNotFilter → true, so the filter passes the request straight through.
        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
    }
}
