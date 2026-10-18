package com.scisketch.render.controller.oauth;

import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.security.oauth.OAuthProperties;
import com.scisketch.render.service.OAuthService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Discovery documents. An app that gets a 401 from {@code /mcp} follows the
 * {@code resource_metadata} pointer to the first document (RFC 9728), which names this server as
 * the authorization server, whose own document (RFC 8414) lists the endpoints. The trailing
 * {@code /**} accepts the path-suffixed forms some clients probe, e.g. {@code .../oauth-protected-resource/mcp}.
 */
@RestController
@PublicEndpoint
public class OAuthMetadataController {
    private final OAuthProperties props;

    public OAuthMetadataController(OAuthProperties props) {
        this.props = props;
    }

    @GetMapping({ "/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/**" })
    public ResponseEntity<?> protectedResource() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("resource", props.resourceUrl());
        doc.put("authorization_servers", List.of(props.issuer()));
        doc.put("scopes_supported", List.copyOf(OAuthService.GRANTABLE_SCOPES));
        doc.put("bearer_methods_supported", List.of("header"));
        doc.put("resource_name", "SciSketch");
        return cached(doc);
    }

    @GetMapping({ "/.well-known/oauth-authorization-server", "/.well-known/oauth-authorization-server/**" })
    public ResponseEntity<?> authorizationServer() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("issuer", props.issuer());
        doc.put("authorization_endpoint", props.authorizationUrl());
        doc.put("token_endpoint", props.tokenEndpoint());
        doc.put("registration_endpoint", props.registrationEndpoint());
        doc.put("revocation_endpoint", props.revocationEndpoint());
        doc.put("response_types_supported", List.of("code"));
        doc.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        doc.put("code_challenge_methods_supported", List.of("S256"));
        doc.put("token_endpoint_auth_methods_supported", List.of("none"));
        doc.put("scopes_supported", List.copyOf(OAuthService.GRANTABLE_SCOPES));
        doc.put("authorization_response_iss_parameter_supported", true);
        return cached(doc);
    }

    private static ResponseEntity<?> cached(Map<String, Object> doc) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic()).body(doc);
    }
}
