package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class McpSupportTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String message(ResponseEntity<?> response) {
        return assertThrows(McpToolException.class, () -> McpSupport.body(JSON, response)).getMessage();
    }

    @Test
    void anActionableConflictReasonIsPassedOn() {
        assertEquals("This sketch is published as a template. Unpublish it first, then delete.",
                message(ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "This sketch is published as a template. Unpublish it first, then delete."))));
        assertEquals("Name is required", message(ResponseEntity.badRequest().body(Map.of("error", "Name is required"))));
    }

    @Test
    void reasonsAreClippedAndServerErrorsStayGeneric() {
        assertEquals(201, message(ResponseEntity.badRequest().body(Map.of("error", "x".repeat(500)))).length());   // 200 chars + ellipsis... plus nothing else
        String internal = message(ResponseEntity.internalServerError().body(Map.of("error", "org.postgresql.util.PSQLException: password=hunter2")));
        assertEquals("SciSketch had an internal error. Try again later.", internal);
        assertEquals("Not allowed: you do not have access to that item.", message(ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "secret reason"))));
        assertEquals("Not found.", message(ResponseEntity.status(HttpStatus.NOT_FOUND).build()));
    }

    @Test
    void successBodiesPassThrough() {
        assertEquals("x", McpSupport.body(JSON, ResponseEntity.ok(Map.of("a", "x"))).get("a").asText());
    }
}
