package com.scisketch.render.filter;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.http.HttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Verifies the CSRF defence: state-changing requests are rejected unless they carry the custom
 * {@code X-Requested-With} header that a cross-site attacker cannot set.
 */
class CsrfHeaderFilterTest {

    private final CsrfHeaderFilter filter = new CsrfHeaderFilter();

    @Test
    void blocksMutatingRequestWithoutHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sketch/v1/create");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(HttpServletResponse.SC_FORBIDDEN, response.getStatus());
        assertNull(chain.getRequest(), "forged request must not reach the controller");
    }

    @Test
    void allowsMutatingRequestWithHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/sketch/v1/abc");
        request.addHeader("X-Requested-With", "XMLHttpRequest");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest());
    }

    @Test
    void ignoresSafeMethods() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sketch/v1/list");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "GET requests are exempt from the CSRF header requirement");
    }

    @Test
    void ignoresPublicAuthEndpoints() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/v1/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "login must work as a top-level cross-site navigation");
    }

    @Test
    void skipsRequestsAuthenticatedByAnApiToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sketch/v1/create");
        request.setAttribute(ApiTokenAuthFilter.AUTH_KIND_ATTR, ApiTokenAuthFilter.AUTH_KIND_API_TOKEN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNotNull(chain.getRequest(), "a bearer-token request cannot be forged cross-site, so CSRF does not apply");
    }
}
