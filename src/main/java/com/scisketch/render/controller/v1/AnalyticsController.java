package com.scisketch.render.controller.v1;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/analytics")
public class AnalyticsController {

    private static final Logger LOGGER = Logger.getLogger(AnalyticsController.class.getName());

    private final RestTemplate restTemplate;
    private final String utilsUrl;
    private final String internalToken;

    public AnalyticsController(RestTemplate restTemplate,
                               @Value("${scisketch.utils.url:http://localhost:5001}") String utilsUrl,
                               @Value("${scisketch.utils.token:secret_token}") String internalToken) {
        this.restTemplate = restTemplate;
        this.utilsUrl = utilsUrl;
        this.internalToken = internalToken;
    }

    @PostMapping("/{action}")
    public ResponseEntity<?> proxyAnalytics(
            @PathVariable String action,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal String userId) {
        try {
            if (userId == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Unauthorized"));
            }

            String targetUrl = utilsUrl + "/analytics/" + action;

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("x-internal-token", internalToken);

            HttpEntity<Map<String, Object>> requestEntity = new HttpEntity<>(body, headers);

            ResponseEntity<Map> response = restTemplate.postForEntity(targetUrl, requestEntity, Map.class);
            return ResponseEntity.status(response.getStatusCode()).body(response.getBody());
        } catch (Exception e) {
            LOGGER.severe("Analytics proxy failed for " + action + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }
}
