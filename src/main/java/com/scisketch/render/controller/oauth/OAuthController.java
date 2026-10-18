package com.scisketch.render.controller.oauth;

import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.modal.OAuthClient;
import com.scisketch.render.security.oauth.OAuthException;
import com.scisketch.render.security.oauth.OAuthProperties;
import com.scisketch.render.security.oauth.OAuthRateLimiter;
import com.scisketch.render.service.OAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The machine-facing OAuth endpoints: dynamic client registration (RFC 7591), the token endpoint
 * (RFC 6749 §3.2) and revocation (RFC 7009). They carry no cookie and no bearer token -- the app
 * proves itself with the one-time code + PKCE verifier or a refresh token -- so they are public
 * and exempt from the cookie-CSRF header rule.
 */
@RestController
@PublicEndpoint
public class OAuthController {
    private static final Duration MINUTE = Duration.ofMinutes(1);

    private final OAuthService oauth;
    private final OAuthRateLimiter limiter;
    private final OAuthProperties props;

    public OAuthController(OAuthService oauth, OAuthRateLimiter limiter, OAuthProperties props) {
        this.oauth = oauth;
        this.limiter = limiter;
        this.props = props;
    }

    @PostMapping(value = "/oauth/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> register(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        if (!limiter.tryAcquire("register:" + request.getRemoteAddr(), props.registerPerHour(), Duration.ofHours(1))) {
            throw new OAuthException(429, "slow_down", "Too many registrations. Try again later.");
        }
        Object method = body.get("token_endpoint_auth_method");
        if (method != null && !"none".equals(method)) {
            throw OAuthException.badRequest("invalid_client_metadata", "Only public clients (token_endpoint_auth_method=none) are supported.");
        }
        List<String> uris = new ArrayList<>();
        if (body.get("redirect_uris") instanceof List<?> list) {
            for (Object o : list) {
                uris.add(o instanceof String s ? s : null);
            }
        }
        OAuthClient client = oauth.register(body.get("client_name") instanceof String s ? s : null, uris);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("client_id", client.getClientId());
        out.put("client_id_issued_at", client.getCreatedAt().toEpochSecond(ZoneOffset.UTC));
        out.put("client_name", client.getClientName());
        out.put("redirect_uris", client.getRedirectUriList());
        out.put("token_endpoint_auth_method", "none");
        out.put("grant_types", List.of("authorization_code", "refresh_token"));
        out.put("response_types", List.of("code"));
        out.put("scope", String.join(" ", client.getMaxScopeSet()));
        return noStore(ResponseEntity.status(HttpStatus.CREATED)).body(out);
    }

    @PostMapping(value = "/oauth/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<?> token(@RequestParam Map<String, String> p, HttpServletRequest request) {
        if (!limiter.tryAcquire("token:" + request.getRemoteAddr(), 120, MINUTE)) {
            throw new OAuthException(429, "slow_down", "Too many requests. Slow down.");
        }
        String grantType = p.get("grant_type");
        OAuthService.TokenResponse t;
        if ("authorization_code".equals(grantType)) {
            t = oauth.exchangeCode(p.get("client_id"), p.get("code"), p.get("redirect_uri"),
                    p.get("code_verifier"), p.get("resource"));
        } else if ("refresh_token".equals(grantType)) {
            t = oauth.refresh(p.get("client_id"), p.get("refresh_token"));
        } else {
            throw OAuthException.badRequest("unsupported_grant_type", "Use authorization_code or refresh_token.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("access_token", t.accessToken());
        out.put("token_type", "Bearer");
        out.put("expires_in", t.expiresInSeconds());
        out.put("refresh_token", t.refreshToken());
        out.put("scope", t.scope());
        return noStore(ResponseEntity.ok()).body(out);
    }

    @PostMapping(value = "/oauth/revoke", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<?> revoke(@RequestParam Map<String, String> p, HttpServletRequest request) {
        if (!limiter.tryAcquire("revoke:" + request.getRemoteAddr(), 60, MINUTE)) {
            throw new OAuthException(429, "slow_down", "Too many requests. Slow down.");
        }
        oauth.revoke(p.get("token"));
        return ResponseEntity.ok().build();
    }

    @ExceptionHandler(OAuthException.class)
    public ResponseEntity<Map<String, String>> onError(OAuthException e) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("error", e.error());
        body.put("error_description", e.getMessage());
        return noStore(ResponseEntity.status(e.status())).body(body);
    }

    private static ResponseEntity.BodyBuilder noStore(ResponseEntity.BodyBuilder builder) {
        return builder.cacheControl(CacheControl.noStore()).header("Pragma", "no-cache");
    }
}
