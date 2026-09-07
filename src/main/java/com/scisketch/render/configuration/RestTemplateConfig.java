package com.scisketch.render.configuration;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Configuration
public class RestTemplateConfig {

    /**
     * Explicitly forces the classic HttpURLConnection-based request factory instead of
     * whatever RestTemplateBuilder auto-selects.
     *
     * Root cause this works around: with no Apache HttpClient/OkHttp on the classpath,
     * Spring Boot 3.2+'s RestTemplateBuilder defaults to the JDK's built-in
     * java.net.http.HttpClient, which attempts an HTTP/1.1 -> HTTP/2 cleartext upgrade
     * ("Upgrade: h2c") on every plain-http:// request by default. uvicorn's h11 HTTP
     * implementation (used by scisketch-platform) tolerates that upgrade attempt for small
     * bodies, but its parser breaks outright for a large one -- and every export/thumbnail
     * call carries a large scene-graph JSON body -- returning a bare `400 "Invalid HTTP
     * request received."` before the request ever reaches FastAPI's routing or auth.
     * Reproduced directly: the exact same warning pair ("Unsupported upgrade request." /
     * "Invalid HTTP request received.") appears in scisketch-platform's logs for a
     * large-bodied request carrying h2c upgrade headers, and disappears once those headers
     * are absent. SimpleClientHttpRequestFactory wraps HttpURLConnection, which has no
     * HTTP/2 support at all, so it never sends an Upgrade header in the first place --
     * this was a pre-existing incompatibility with plain-HTTP/1.1 servers, not something
     * scisketch-utils/node-microservice ever exercised since their HTTP/1.1-only servers
     * apparently tolerated the same upgrade attempt without breaking.
     */
    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) {
        return builder.requestFactory(SimpleClientHttpRequestFactory::new).build();
    }
}
