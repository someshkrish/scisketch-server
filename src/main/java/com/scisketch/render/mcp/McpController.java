package com.scisketch.render.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.filter.ApiTokenAuthFilter;
import com.scisketch.render.security.apitoken.ApiTokenAuthentication;
import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.security.oauth.OAuthProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The MCP endpoint ({@code /mcp}) -- lets Claude use SciSketch through the user's own API token.
 * Stateless Streamable HTTP: one JSON-RPC message per POST, answered with {@code application/json}.
 *
 * <p>Security: only {@link ApiTokenAuthentication} callers are served (never a browser session), the
 * {@code Origin} header is checked against an allow-list (DNS-rebinding defence required by the MCP spec),
 * and each tool enforces its own scope. {@code @TokenScope("*")} below only means "any valid token may
 * reach this handler" -- {@link McpProtocol} then applies the per-tool scope; this is the only handler
 * allowed to use {@link TokenScope#ANY}.</p>
 */
@RestController
@RequestMapping("/mcp")
@TokenScope(TokenScope.ANY)
public class McpController {
    /** Generous for any real MCP message; the one big payload is a pasted dataset (`create_dataset`). Stops oversized bodies early. */
    static final int MAX_BODY_CHARS = 320 * 1024;

    private final McpProtocol protocol;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final List<String> allowedOrigins;

    public McpController(McpProtocol protocol, ObjectMapper mapper,
            @Value("${mcp.enabled:true}") boolean enabled,
            @Value("${mcp.allowed-origins:}") String allowedOrigins,
            OAuthProperties oauth) {
        this.protocol = protocol;
        this.mapper = mapper;
        this.enabled = enabled;
        // Configured browser origins, plus the one built-in extension (it calls /mcp from its own origin).
        this.allowedOrigins = Stream.concat(
                Arrays.stream(allowedOrigins.split(",")).map(String::trim).filter(s -> !s.isEmpty()),
                oauth.extensionOrigins().stream()).distinct().toList();
    }

    @PostMapping
    public ResponseEntity<?> post(@RequestBody String body, HttpServletRequest request) {
        if (!enabled) {
            return ResponseEntity.notFound().build();
        }
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !allowedOrigins.contains(origin)) {
            return jsonError(HttpStatus.FORBIDDEN, McpProtocol.INVALID_REQUEST, "Origin not allowed.");
        }
        String version = request.getHeader("MCP-Protocol-Version");
        if (version != null && !McpProtocol.isSupportedVersion(version)) {
            return jsonError(HttpStatus.BAD_REQUEST, McpProtocol.INVALID_REQUEST, "Unsupported MCP-Protocol-Version.");
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof ApiTokenAuthentication token)) {
            // A signed-in browser session is deliberately not accepted here: MCP is for API tokens only.
            return jsonError(HttpStatus.FORBIDDEN, McpProtocol.INVALID_REQUEST, "The MCP endpoint requires an API token.");
        }
        if (body.length() > MAX_BODY_CHARS) {
            return jsonError(HttpStatus.PAYLOAD_TOO_LARGE, McpProtocol.INVALID_REQUEST, "Request too large.");
        }

        JsonNode message;
        try {
            message = mapper.readTree(body);
        } catch (JsonProcessingException e) {
            return jsonError(HttpStatus.BAD_REQUEST, McpProtocol.PARSE_ERROR, "Parse error.");
        }
        if (message == null || message.isArray()) {
            return jsonError(HttpStatus.BAD_REQUEST, McpProtocol.INVALID_REQUEST, "Send one JSON-RPC message per request (batches are not supported).");
        }

        McpProtocol.CallContext ctx = new McpProtocol.CallContext(
                (String) token.getPrincipal(),
                token.getTokenId(),
                token.getTokenName(),
                token.getScopes(),
                detail -> request.setAttribute(ApiTokenAuthFilter.AUDIT_DETAIL_ATTR, detail));
        Optional<JsonNode> response = protocol.handle(message, ctx);
        return response
                .<ResponseEntity<?>>map(r -> ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(r))
                .orElseGet(() -> ResponseEntity.accepted().build());
    }

    /** No server-initiated stream is offered, which the spec says to signal with 405. */
    @GetMapping
    public ResponseEntity<?> get() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "POST").build();
    }

    /** Stateless: there is no session to terminate. */
    @DeleteMapping
    public ResponseEntity<?> delete() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "POST").build();
    }

    private static ResponseEntity<?> jsonError(HttpStatus status, int code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(McpProtocol.error(null, code, message));
    }
}
