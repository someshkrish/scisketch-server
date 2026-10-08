package com.scisketch.render.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.scisketch.render.controller.v1.LintController;
import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.mcp.lint.SlideLint;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LintControllerTest {
    @Test
    void servesTheSharedRulesPubliclyWithAStableEtag() throws Exception {
        assertNotNull(LintController.class.getMethod("rules").getAnnotation(PublicEndpoint.class), "guests use the editor too");
        ResponseEntity<JsonNode> a = new LintController().rules();
        assertEquals(200, a.getStatusCode().value());
        JsonNode body = a.getBody();
        assertEquals(SlideLint.RULES.size(), body.get("rules").size());
        assertEquals(60, body.at("/global/maxIssues").asInt());
        assertTrue(a.getHeaders().getETag().startsWith("\""));
        assertEquals(a.getHeaders().getETag(), new LintController().rules().getHeaders().getETag());
        assertTrue(a.getHeaders().getCacheControl().contains("no-cache"));
    }
}
