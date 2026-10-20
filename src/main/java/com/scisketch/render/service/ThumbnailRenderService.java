package com.scisketch.render.service;

import com.scisketch.render.security.ServiceIdentityTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

@Service
public class ThumbnailRenderService {

    private static final Logger LOGGER = Logger.getLogger(ThumbnailRenderService.class.getName());

    private final RestTemplate restTemplate;
    private final ServiceIdentityTokenService tokenService;

    /** Thumbnails follow the full platform, not an export-only host: they are frequent, and a small host billed by uptime should only serve exports. */
    @Value("${platform.url:${export.microservice.url:http://scisketch-node-microservice:4000}}")
    private String nodeMicroserviceUrl;

    @Value("${platform.spring-service.secret}")
    private String springServiceSecret;

    @Value("${spring.application.url:http://scisketch-server:8080}")
    private String serverUrl;

    public ThumbnailRenderService(RestTemplate restTemplate, ServiceIdentityTokenService tokenService) {
        this.restTemplate = restTemplate;
        this.tokenService = tokenService;
    }

    @Async
    public void renderThumbnailAsync(String userId, String sketchId, Map<String, Object> sceneGraph) {
        renderThumbnailAsync(userId, sketchId, sceneGraph, null);
    }

    @Async
    public void renderThumbnailAsync(String userId, String sketchId, Map<String, Object> sceneGraph, String customKey) {
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("sketchId", sketchId);
            payload.put("userId", userId);
            payload.put("sceneGraph", sceneGraph);
            payload.put("callbackUrl", serverUrl + "/internal/callbacks/thumbnail");
            if (customKey != null && !customKey.isBlank()) {
                payload.put("customKey", customKey);
            }

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));

            HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

            String url = nodeMicroserviceUrl + "/internal/thumbnails";
            LOGGER.info("Sending thumbnail request for sketch " + sketchId + " with customKey " + customKey + " to Node worker");

            ResponseEntity<Map> response = restTemplate.postForEntity(url, request, Map.class);

            if (!response.getStatusCode().is2xxSuccessful()) {
                LOGGER.severe("Node service returned non-2xx status for thumbnail: " + response.getStatusCode());
            }
        } catch (Exception e) {
            LOGGER.severe("Failed to send thumbnail request for sketch " + sketchId + ": " + e.getMessage());
        }
    }
}
