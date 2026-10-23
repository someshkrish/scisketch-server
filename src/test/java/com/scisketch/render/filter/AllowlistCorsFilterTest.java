package com.scisketch.render.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AllowlistCorsFilterTest {
    private static final String SLATE = "https://scisketch-client-nstzordy.onslate.com";

    private MockHttpServletResponse run(AllowlistCorsFilter filter, MockHttpServletRequest request, MockFilterChain chain) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private MockHttpServletRequest request(String method, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/auth/v1/me");
        if (origin != null) request.addHeader("Origin", origin);
        return request;
    }

    @Test
    void preflightFromAllowedOriginIsAnsweredWithoutReachingTheChain() throws Exception {
        MockHttpServletRequest request = request("OPTIONS", SLATE);
        request.addHeader("Access-Control-Request-Method", "POST");
        request.addHeader("Access-Control-Request-Headers", "content-type,x-requested-with");
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = run(new AllowlistCorsFilter(SLATE + "/"), request, chain);

        assertThat(response.getStatus()).isEqualTo(204);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(SLATE);
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isEqualTo("true");
        assertThat(response.getHeader("Access-Control-Allow-Headers")).isEqualTo("content-type,x-requested-with");
        assertThat(response.getHeader("Access-Control-Allow-Methods")).contains("DELETE");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void actualRequestFromAllowedOriginGetsHeadersAndContinues() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = run(new AllowlistCorsFilter("https://other.example.com, " + SLATE), request("GET", SLATE), chain);

        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo(SLATE);
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isEqualTo("true");
        assertThat(response.getHeaders("Vary")).contains("Origin");
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void foreignOriginIsPassedThroughUntouchedNotRejected() throws Exception {
        // The Vercel proxy and the browser extension send an Origin that is not on the list: must behave as before.
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletRequest request = request("OPTIONS", "https://evil.example.com");
        request.addHeader("Access-Control-Request-Method", "POST");

        MockHttpServletResponse response = run(new AllowlistCorsFilter(SLATE), request, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isNull();
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void emptyListAndMissingOriginDoNothing() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = run(new AllowlistCorsFilter(""), request("GET", SLATE), chain);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(chain.getRequest()).isNotNull();

        MockFilterChain chain2 = new MockFilterChain();
        MockHttpServletResponse response2 = run(new AllowlistCorsFilter(SLATE), request("GET", null), chain2);
        assertThat(response2.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(chain2.getRequest()).isNotNull();
    }

    @Test
    void wildcardsAndPathsAreRefusedAtStartup() {
        assertThatThrownBy(() -> new AllowlistCorsFilter("*")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AllowlistCorsFilter("https://*.onslate.com")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AllowlistCorsFilter("https://app.example.com/dashboard")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AllowlistCorsFilter("app.example.com")).isInstanceOf(IllegalStateException.class);
    }
}
