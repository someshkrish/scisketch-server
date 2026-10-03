package com.scisketch.render.service;

import com.scisketch.render.security.ServiceIdentityTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Synchronous single-image renders on {@code scisketch-platform}: one slide or one chart as a PNG
 * at a chosen resolution (platform endpoints {@code POST /internal/slides/render} and
 * {@code POST /internal/charts/render}). The platform answers with the raw PNG bytes, which the
 * caller stores itself under the importing user.
 *
 * <p>Same internal-auth hop as {@link ThumbnailRenderService}: a signed token from
 * {@code platform.spring-service.secret} in {@code x-internal-service-token}, to
 * {@code export.microservice.url} (which points at the platform in the platform compose file).</p>
 */
@Service
public class PlatformRenderClient {

    private static final Logger LOGGER = Logger.getLogger(PlatformRenderClient.class.getName());

    private final RestTemplate restTemplate;
    private final ServiceIdentityTokenService tokenService;

    @Value("${export.microservice.url:http://scisketch-platform:8100}")
    private String platformUrl;

    @Value("${platform.spring-service.secret}")
    private String springServiceSecret;

    public PlatformRenderClient(RestTemplate restTemplate, ServiceIdentityTokenService tokenService) {
        this.restTemplate = restTemplate;
        this.tokenService = tokenService;
    }

    /** One slide of {@code sceneGraph} as a PNG; {@code dpi} 96 = the slide's native pixel size (fractional values allowed). */
    public byte[] renderSlide(Map<String, Object> sceneGraph, String slideId, double dpi) {
        Map<String, Object> body = new HashMap<>();
        body.put("sceneGraph", sceneGraph);
        body.put("slideId", slideId);
        body.put("dpi", dpi);
        return post("/internal/slides/render", body);
    }

    /** One chart re-drawn from its data as a PNG at {@code dpi}. */
    public byte[] renderChart(String chartType, Map<String, Object> chartBody, int dpi) {
        Map<String, Object> body = new HashMap<>();
        body.put("chartType", chartType);
        body.put("body", chartBody);
        body.put("dpi", dpi);
        return post("/internal/charts/render", body);
    }

    private byte[] post(String path, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.IMAGE_PNG));
        headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));
        try {
            ResponseEntity<byte[]> response = restTemplate.postForEntity(platformUrl + path, new HttpEntity<>(body, headers), byte[].class);
            byte[] png = response.getBody();
            if (png == null || png.length == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service returned no image");
            }
            return png;
        } catch (HttpStatusCodeException e) {
            // 4xx from the platform means the input could not be rendered (bad data, unknown chart type); do not
            // relay its body, which can carry internal detail.
            LOGGER.warning("Platform " + path + " responded " + e.getStatusCode());
            if (e.getStatusCode().is4xxClientError()) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "This image can't be rendered from the selected content.");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service failed. Please try again.");
        } catch (RestClientException e) {
            LOGGER.severe("Platform " + path + " unreachable: " + e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The render service is unavailable. Please try again.");
        }
    }
}
