package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;

/** Small helpers shared by tool providers that wrap controller calls. */
final class McpSupport {
    private McpSupport() {
    }

    /** Unwraps a controller's response: an error status becomes a model-safe tool error, never the controller's own message. */
    static JsonNode body(ObjectMapper mapper, ResponseEntity<?> response) {
        if (response.getStatusCode().isError()) {
            int status = response.getStatusCode().value();
            // 400/409/422 carry a short, user-facing reason ("Name is required", "published as a template, unpublish first");
            // 5xx bodies can carry internals, so those stay generic.
            if ((status == 400 || status == 409 || status == 422) && response.getBody() instanceof java.util.Map<?, ?> m
                    && m.get("error") instanceof String reason && !reason.isBlank()) {
                throw new McpToolException(McpBounds.clip(reason, 200));
            }
            throw new McpToolException(McpProtocol.describe(status));
        }
        Object body = response.getBody();
        return body == null ? mapper.nullNode() : mapper.valueToTree(body);
    }
}
