package com.scisketch.render.filter;

import com.scisketch.render.security.ServiceIdentityTokenService;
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
 * Verifies the centralised internal-route guard: {@code /internal/**} is unreachable without a
 * validly signed service-identity token, closing the "new endpoint forgot the manual check" gap.
 */
class InternalAuthFilterTest {

    private static final String SECRET = "a-strong-platform-service-secret-value";

    private final ServiceIdentityTokenService tokenService = new ServiceIdentityTokenService();

    private InternalAuthFilter newFilter() {
        InternalAuthFilter filter = new InternalAuthFilter(tokenService);
        ReflectionTestUtils.setField(filter, "platformServiceSecret", SECRET);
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
    void rejectsInternalRequestWithWrongSignature() throws Exception {
        InternalAuthFilter filter = newFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/callbacks/exports");
        request.addHeader("x-internal-service-token", tokenService.issue("a-different-secret", "scisketch-platform"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(HttpServletResponse.SC_UNAUTHORIZED, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void rejectsExpiredToken() throws Exception {
        InternalAuthFilter filter = newFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/internal/callbacks/exports");
        String expired = expiredToken(SECRET, "scisketch-platform");
        request.addHeader("x-internal-service-token", expired);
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
        request.addHeader("x-internal-service-token", tokenService.issue(SECRET, "scisketch-platform"));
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

    /** Builds a token with an already-past `exp` claim by issuing against a stub secret then
     * re-signing a payload with exp forced into the past -- simplest way to exercise the
     * expiry branch without sleeping the test. */
    private String expiredToken(String secret, String issuer) {
        long past = java.time.Instant.now().getEpochSecond() - 3600;
        String payloadJson = "{\"iss\":\"" + issuer + "\",\"iat\":" + (past - 60) + ",\"exp\":" + past + "}";
        String payloadB64 = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(payloadB64.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            return payloadB64 + "." + signature;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
