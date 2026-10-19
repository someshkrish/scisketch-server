package com.scisketch.render.security.oauth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/** The OAuth server's public addresses and lifetimes. See docs/notes-feature/OAUTH_PLAN.md. */
@Component
public class OAuthProperties {
    public static final String EXTENSION_CLIENT_ID = "scisketch-extension";

    private final String issuer;
    private final String authorizationUrl;
    private final int accessTokenMinutes;
    private final int refreshTokenDays;
    private final int refreshMaxDays;
    private final int codeSeconds;
    private final int maxDynamicClients;
    private final int registerPerHour;
    private final List<String> extensionRedirectUris;
    private final String extensionScopes;

    public OAuthProperties(
            @Value("${oauth.issuer:http://localhost:8080}") String issuer,
            @Value("${oauth.authorization-url:http://localhost:3000/oauth/authorize}") String authorizationUrl,
            @Value("${oauth.access-token-minutes:60}") int accessTokenMinutes,
            @Value("${oauth.refresh-token-days:30}") int refreshTokenDays,
            @Value("${oauth.refresh-max-days:90}") int refreshMaxDays,
            @Value("${oauth.code-seconds:60}") int codeSeconds,
            @Value("${oauth.max-dynamic-clients:10000}") int maxDynamicClients,
            @Value("${oauth.register-per-hour:20}") int registerPerHour,
            @Value("${oauth.extension-redirect-uris:}") String extensionRedirectUris,
            @Value("${oauth.extension-scopes:profile:read notes:capture}") String extensionScopes) {
        this.issuer = stripTrailingSlash(issuer);
        this.authorizationUrl = authorizationUrl;
        this.accessTokenMinutes = accessTokenMinutes;
        this.refreshTokenDays = refreshTokenDays;
        this.refreshMaxDays = refreshMaxDays;
        this.codeSeconds = codeSeconds;
        this.maxDynamicClients = maxDynamicClients;
        this.registerPerHour = registerPerHour;
        this.extensionRedirectUris = Arrays.stream(extensionRedirectUris.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        this.extensionScopes = extensionScopes;
    }

    /** The MCP endpoint, as a client enters it. This is the OAuth {@code resource}. */
    public String resourceUrl() { return issuer + "/mcp"; }
    public String resourceMetadataUrl() { return issuer + "/.well-known/oauth-protected-resource"; }
    public String tokenEndpoint() { return issuer + "/oauth/token"; }
    public String registrationEndpoint() { return issuer + "/oauth/register"; }
    public String revocationEndpoint() { return issuer + "/oauth/revoke"; }

    public String issuer() { return issuer; }
    public String authorizationUrl() { return authorizationUrl; }
    public int accessTokenMinutes() { return accessTokenMinutes; }
    public int refreshTokenDays() { return refreshTokenDays; }
    public int refreshMaxDays() { return refreshMaxDays; }
    public int codeSeconds() { return codeSeconds; }
    public int maxDynamicClients() { return maxDynamicClients; }
    /** Registrations one client address may make per hour. */
    public int registerPerHour() { return registerPerHour; }
    public List<String> extensionRedirectUris() { return extensionRedirectUris; }
    public String extensionScopes() { return extensionScopes; }

    /**
     * The browser origin(s) the built-in extension's requests carry: a Chrome extension with id
     * {@code abc} signs in at {@code https://abc.chromiumapp.org/...} and calls the API from
     * {@code chrome-extension://abc}. Derived from the registered redirect addresses, so only the
     * one extension id configured here is ever trusted.
     */
    public List<String> extensionOrigins() {
        return extensionRedirectUris.stream()
                .map(OAuthProperties::hostOf)
                .filter(h -> h != null && h.endsWith(".chromiumapp.org"))
                .map(h -> "chrome-extension://" + h.substring(0, h.length() - ".chromiumapp.org".length()))
                .distinct()
                .toList();
    }

    private static String hostOf(String uri) {
        try {
            return java.net.URI.create(uri).getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String stripTrailingSlash(String s) {
        return s != null && s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
