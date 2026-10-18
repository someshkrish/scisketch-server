package com.scisketch.render.controller.oauth;

import com.scisketch.render.filter.CurrentOrgContext;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.security.apitoken.ApiScope;
import com.scisketch.render.security.oauth.OAuthException;
import com.scisketch.render.security.oauth.OAuthProperties;
import com.scisketch.render.security.oauth.OAuthRateLimiter;
import com.scisketch.render.security.oauth.OAuthRedirects;
import com.scisketch.render.service.OAuthService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The consent screen's two calls. They need the signed-in browser session (cookie + the
 * {@code X-Requested-With} header), and are on the token hard-deny list, so an API token can never
 * approve another app. The web page at {@code oauth.authorization-url} is the authorization
 * endpoint a client sends the user to; it calls {@code authorize-info} to render, then
 * {@code authorize} with the decision and navigates to the returned {@code redirectTo}.
 */
@RestController
@RequestMapping("/oauth/v1")
public class OAuthConsentController {
    private final OAuthService oauth;
    private final OAuthProperties props;
    private final OAuthRateLimiter limiter;
    private final OrgMembershipRepository memberships;

    public OAuthConsentController(OAuthService oauth, OAuthProperties props, OAuthRateLimiter limiter,
            OrgMembershipRepository memberships) {
        this.oauth = oauth;
        this.props = props;
        this.limiter = limiter;
        this.memberships = memberships;
    }

    public record Decision(String clientId, String redirectUri, String scope, String responseType,
            String codeChallenge, String codeChallengeMethod, String state, String resource,
            String decision, List<String> scopes, String orgId) {
    }

    @GetMapping("/authorize-info")
    public ResponseEntity<?> info(@AuthenticationPrincipal String userId, @RequestParam Map<String, String> p) {
        throttle(userId);
        OAuthService.ValidatedRequest v = oauth.validate(toRequest(p.get("client_id"), p.get("redirect_uri"),
                p.get("scope"), p.get("response_type"), p.get("code_challenge"), p.get("code_challenge_method"),
                p.get("state"), p.get("resource")));

        Map<String, Object> client = new LinkedHashMap<>();
        client.put("name", v.client().getClientName());
        client.put("redirectHost", OAuthRedirects.displayHost(v.redirectUri()));
        // Built-in clients are ours; self-registered ones are not, and the page says so.
        client.put("verified", "STATIC".equals(v.client().getRegistration()));

        List<Map<String, Object>> scopes = v.offeredScopes().stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scope", s);
            m.put("group", ApiScope.fromValue(s).map(ApiScope::group).orElse(""));
            return m;
        }).toList();

        String active = CurrentOrgContext.get();
        List<Map<String, Object>> workspaces = memberships.findByUser_IdAndStatus(userId, MembershipStatus.ACTIVE).stream()
                .map(m -> {
                    Map<String, Object> w = new LinkedHashMap<>();
                    w.put("id", m.getOrg().getId());
                    w.put("name", m.getOrg().getName());
                    w.put("active", m.getOrg().getId().equals(active));
                    return w;
                }).toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client", client);
        body.put("scopes", scopes);
        body.put("workspaces", workspaces);
        return noStore(body);
    }

    @PostMapping("/authorize")
    public ResponseEntity<?> authorize(@AuthenticationPrincipal String userId, @RequestBody Decision d) {
        throttle(userId);
        OAuthService.ValidatedRequest v = oauth.validate(toRequest(d.clientId(), d.redirectUri(), d.scope(),
                d.responseType(), d.codeChallenge(), d.codeChallengeMethod(), d.state(), d.resource()));

        String redirectTo;
        if ("allow".equals(d.decision())) {
            Set<String> chosen = d.scopes() == null ? Set.of() : new LinkedHashSet<>(d.scopes());
            String code = oauth.issueCode(userId, d.orgId(), v, chosen);
            redirectTo = oauth.redirectUrl(v.redirectUri(), v.state(), Map.of("code", code));
        } else {
            redirectTo = oauth.redirectUrl(v.redirectUri(), v.state(), Map.of(
                    "error", "access_denied", "error_description", "The user denied the request."));
        }
        return noStore(Map.of("redirectTo", redirectTo));
    }

    /**
     * 400 with the OAuth error. When the app and its redirect URI were verified, {@code redirectTo}
     * lets the page send the user back to the app with the error; otherwise the page shows it itself.
     */
    @ExceptionHandler(OAuthException.class)
    public ResponseEntity<Map<String, Object>> onError(OAuthException e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.error());
        body.put("error_description", e.getMessage());
        if (e.redirectable()) {
            body.put("redirectTo", oauth.redirectUrl(e.redirectUri(), e.state(),
                    Map.of("error", e.error(), "error_description", e.getMessage())));
        }
        return ResponseEntity.status(e.status() == 429 ? 429 : 400).cacheControl(CacheControl.noStore()).body(body);
    }

    private void throttle(String userId) {
        if (!limiter.tryAcquire("consent:" + userId, 60, Duration.ofMinutes(1))) {
            throw new OAuthException(429, "slow_down", "Too many requests. Slow down.");
        }
    }

    private static OAuthService.AuthorizeRequest toRequest(String clientId, String redirectUri, String scope,
            String responseType, String challenge, String method, String state, String resource) {
        return new OAuthService.AuthorizeRequest(clientId, redirectUri, scope, responseType, challenge, method, state, resource);
    }

    private static ResponseEntity<?> noStore(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
