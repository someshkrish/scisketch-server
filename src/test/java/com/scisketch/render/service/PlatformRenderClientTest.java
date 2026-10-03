package com.scisketch.render.service;

import com.scisketch.render.security.ServiceIdentityTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlatformRenderClientTest {

    private RestTemplate restTemplate;
    private PlatformRenderClient client;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        client = new PlatformRenderClient(restTemplate, new ServiceIdentityTokenService());
        ReflectionTestUtils.setField(client, "platformUrl", "http://platform:8100");
        ReflectionTestUtils.setField(client, "springServiceSecret", "spring-secret");
    }

    @Test
    @SuppressWarnings("unchecked")
    void slideRenderPostsToTheSlideEndpointWithTokenAndReturnsTheBytes() {
        byte[] png = {1, 2, 3};
        when(restTemplate.postForEntity(eq("http://platform:8100/internal/slides/render"), any(), eq(byte[].class)))
                .thenReturn(ResponseEntity.ok(png));

        byte[] out = client.renderSlide(Map.of("layers", java.util.List.of()), "s1", 300.0);

        assertArrayEquals(png, out);
        ArgumentCaptor<HttpEntity<Map<String, Object>>> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(eq("http://platform:8100/internal/slides/render"), sent.capture(), eq(byte[].class));
        HttpHeaders headers = sent.getValue().getHeaders();
        assertNotNull(headers.getFirst("x-internal-service-token"));
        assertEquals(MediaType.APPLICATION_JSON, headers.getContentType());
        assertEquals(java.util.List.of(MediaType.IMAGE_PNG), headers.getAccept());
        Map<String, Object> body = sent.getValue().getBody();
        assertEquals("s1", body.get("slideId"));
        assertEquals(300.0, body.get("dpi"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void chartRenderPostsChartTypeBodyAndDpi() {
        when(restTemplate.postForEntity(eq("http://platform:8100/internal/charts/render"), any(), eq(byte[].class)))
                .thenReturn(ResponseEntity.ok(new byte[] {9}));
        client.renderChart("bar", Map.of("data", 1), 600);
        ArgumentCaptor<HttpEntity<Map<String, Object>>> sent = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(eq("http://platform:8100/internal/charts/render"), sent.capture(), eq(byte[].class));
        assertEquals("bar", sent.getValue().getBody().get("chartType"));
        assertEquals(600, sent.getValue().getBody().get("dpi"));
        assertEquals(Map.of("data", 1), sent.getValue().getBody().get("body"));
    }

    @Test
    void aPlatform4xxBecomes422WithoutRelayingItsBody() {
        when(restTemplate.postForEntity(any(String.class), any(), eq(byte[].class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.UNPROCESSABLE_ENTITY, "x", HttpHeaders.EMPTY,
                        "internal host details".getBytes(), null));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> client.renderChart("bar", Map.of(), 150));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatusCode());
        assertEquals(false, ex.getReason().contains("internal host"));
    }

    @Test
    void aPlatform5xxAndAnUnreachablePlatformBecome502() {
        when(restTemplate.postForEntity(any(String.class), any(), eq(byte[].class)))
                .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "x", HttpHeaders.EMPTY, new byte[0], null));
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, () -> client.renderSlide(Map.of(), "s", 96.0)).getStatusCode());

        when(restTemplate.postForEntity(any(String.class), any(), eq(byte[].class)))
                .thenThrow(new ResourceAccessException("connection refused"));
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, () -> client.renderSlide(Map.of(), "s", 96.0)).getStatusCode());
    }

    @Test
    void anEmptyResponseBodyIs502() {
        when(restTemplate.postForEntity(any(String.class), any(), eq(byte[].class))).thenReturn(ResponseEntity.ok(new byte[0]));
        assertEquals(HttpStatus.BAD_GATEWAY,
                assertThrows(ResponseStatusException.class, () -> client.renderSlide(Map.of(), "s", 96.0)).getStatusCode());
    }
}
