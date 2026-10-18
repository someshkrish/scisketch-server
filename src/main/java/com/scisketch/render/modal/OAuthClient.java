package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * An application allowed to ask users for access (OAuth client). Always a public client: no secret,
 * PKCE required. {@code STATIC} clients come from config (the browser extension); {@code DYNAMIC}
 * ones register themselves (RFC 7591), which is how claude.ai / ChatGPT / Perplexity / Claude Code connect.
 */
@Entity
@Table(name = "oauth_clients")
public class OAuthClient {
    public static final String STATIC = "STATIC";
    public static final String DYNAMIC = "DYNAMIC";

    @Id
    @Column(name = "client_id", nullable = false, updatable = false, length = 64)
    private String clientId;

    @Column(name = "client_name", nullable = false, length = 100)
    private String clientName;

    @Column(name = "redirect_uris", nullable = false, length = 2500)
    private String redirectUris;

    @Column(nullable = false, updatable = false, length = 10)
    private String registration;

    @Column(name = "max_scopes", nullable = false, length = 1000)
    private String maxScopes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    public OAuthClient() {
    }

    public OAuthClient(String clientId, String clientName, List<String> redirectUris, String registration,
            Set<String> maxScopes) {
        this.clientId = clientId;
        this.clientName = clientName;
        this.redirectUris = String.join(" ", redirectUris);
        this.registration = registration;
        this.maxScopes = String.join(" ", maxScopes);
        this.createdAt = LocalDateTime.now();
    }

    public List<String> getRedirectUriList() {
        return redirectUris == null || redirectUris.isBlank()
                ? List.of()
                : Arrays.asList(redirectUris.trim().split("\\s+"));
    }

    public void setRedirectUriList(List<String> uris) {
        this.redirectUris = String.join(" ", uris);
    }

    public Set<String> getMaxScopeSet() {
        Set<String> out = new LinkedHashSet<>();
        if (maxScopes != null && !maxScopes.isBlank()) {
            out.addAll(Arrays.asList(maxScopes.trim().split("\\s+")));
        }
        return out;
    }

    public void setMaxScopeSet(Set<String> scopes) {
        this.maxScopes = String.join(" ", scopes);
    }

    public String getClientId() { return clientId; }
    public String getClientName() { return clientName; }
    public void setClientName(String clientName) { this.clientName = clientName; }
    public String getRegistration() { return registration; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(LocalDateTime lastUsedAt) { this.lastUsedAt = lastUsedAt; }
}
