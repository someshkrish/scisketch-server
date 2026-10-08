package com.scisketch.render.controller.v1;

import com.fasterxml.jackson.databind.JsonNode;
import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.mcp.lint.LintConfig;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves the slide lint rules' shared definition (thresholds and message keys, {@code lint/rules.json}) to the editor. The Java rules behind the MCP
 * {@code lint_slide} tool read the very same file, so the client's port ({@code scisketch-client/src/features/sketch/lint}) cannot drift on numbers.
 * Public like the i18n bundles: guests use the editor too, and there is nothing user-specific in it. Revalidated with an ETag so a deploy that changes
 * a threshold reaches open editors on their next reload without re-downloading an unchanged file.
 */
@RestController
@RequestMapping("/lint/v1")
public class LintController {

    @PublicEndpoint
    @GetMapping("/rules")
    public ResponseEntity<JsonNode> rules() {
        JsonNode rules = LintConfig.get().json();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .eTag("\"" + Integer.toHexString(rules.toString().hashCode()) + "\"")
                .body(rules);
    }
}
