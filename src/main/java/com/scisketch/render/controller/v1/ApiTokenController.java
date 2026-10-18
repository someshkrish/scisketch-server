package com.scisketch.render.controller.v1;

import com.scisketch.render.filter.CurrentOrgContext;
import com.scisketch.render.modal.ApiToken;
import com.scisketch.render.security.apitoken.ApiScope;
import com.scisketch.render.security.oauth.OAuthRedirects;
import com.scisketch.render.service.ApiTokenService;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.OAuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Account Settings' "API access" section: create, list and revoke personal access tokens.
 *
 * <p>Deliberately has no {@code @TokenScope} and lives under {@code /accounts/}, a hard-denied
 * prefix for token auth -- a token can never mint, list or revoke tokens; only a signed-in
 * browser session can.</p>
 */
@RestController
@RequestMapping("/accounts/v1/tokens")
public class ApiTokenController {
    private final ApiTokenService apiTokenService;
    private final CurrentOrgResolver currentOrgResolver;
    private final OAuthService oauthService;

    public ApiTokenController(ApiTokenService apiTokenService, CurrentOrgResolver currentOrgResolver,
            OAuthService oauthService) {
        this.apiTokenService = apiTokenService;
        this.currentOrgResolver = currentOrgResolver;
        this.oauthService = oauthService;
    }

    public record CreateTokenRequest(String name, Set<String> scopes, Integer expiresInDays, String orgId) {
    }

    @GetMapping
    public ResponseEntity<?> list(@AuthenticationPrincipal String userId) {
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> tokens = apiTokenService.list(userId).stream()
                .map(t -> toDto(t, now))
                .toList();
        // Apps the user approved through OAuth (Connected apps). Revoke with the same DELETE below.
        List<Map<String, Object>> apps = apiTokenService.listConnectedApps(userId).stream()
                .filter(t -> t.getRefreshExpiresAt() != null && t.getRefreshExpiresAt().isAfter(now))
                .map(this::toAppDto)
                .toList();
        return ResponseEntity.ok(Map.of("tokens", tokens, "apps", apps));
    }

    private Map<String, Object> toAppDto(ApiToken t) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", t.getId());
        dto.put("name", t.getName());
        dto.put("clientId", t.getClientId());
        // Where the app's approvals are delivered. The page picks a brand logo from this, not from the
        // app's self-chosen name: anyone can call an app "Claude", only the real one receives codes at claude.ai.
        dto.put("redirectHosts", oauthService.findClient(t.getClientId())
                .map(c -> c.getRedirectUriList().stream().map(OAuthRedirects::displayHost).distinct().toList())
                .orElse(List.of()));
        dto.put("scopes", t.getScopeSet());
        dto.put("orgId", t.getOrg().getId());
        dto.put("orgName", t.getOrg().getName());
        dto.put("createdAt", t.getCreatedAt());
        dto.put("lastUsedAt", t.getLastUsedAt());
        dto.put("validUntil", t.getRefreshExpiresAt());
        return dto;
    }

    /** The scope catalogue, so the client renders the picker from the server's truth. */
    @GetMapping("/scopes")
    public ResponseEntity<?> scopes(@AuthenticationPrincipal String userId) {
        List<Map<String, Object>> scopes = Arrays.stream(ApiScope.values())
                .map(s -> Map.<String, Object>of(
                        "scope", s.value(),
                        "group", s.group(),
                        "destructive", s.destructive()))
                .toList();
        return ResponseEntity.ok(Map.of("scopes", scopes));
    }

    @PostMapping
    public ResponseEntity<?> create(@AuthenticationPrincipal String userId, @RequestBody CreateTokenRequest request) {
        String orgId = request.orgId() != null && !request.orgId().isBlank()
                ? request.orgId()
                : currentOrgResolver.resolve(userId);
        ApiTokenService.CreatedToken created = apiTokenService.create(
                userId, orgId, request.name(), request.scopes(), request.expiresInDays());

        Map<String, Object> body = new LinkedHashMap<>(toDto(created.token(), LocalDateTime.now()));
        // The only time the secret is ever returned.
        body.put("secret", created.secret());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Cache-Control", "no-store")
                .body(body);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> revoke(@AuthenticationPrincipal String userId, @PathVariable String id) {
        apiTokenService.revoke(userId, id);
        return ResponseEntity.noContent().build();
    }

    private static Map<String, Object> toDto(ApiToken t, LocalDateTime now) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", t.getId());
        dto.put("name", t.getName());
        dto.put("prefix", t.getTokenPrefix());
        dto.put("scopes", t.getScopeSet());
        dto.put("orgId", t.getOrg().getId());
        dto.put("orgName", t.getOrg().getName());
        dto.put("createdAt", t.getCreatedAt());
        dto.put("expiresAt", t.getExpiresAt());
        dto.put("lastUsedAt", t.getLastUsedAt());
        dto.put("expired", !t.getExpiresAt().isAfter(now));
        return dto;
    }
}
