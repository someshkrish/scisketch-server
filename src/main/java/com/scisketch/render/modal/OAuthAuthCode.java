package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * A one-time authorization code, valid for about a minute. Only the SHA-256 of the code is stored.
 * Everything the token endpoint must re-check (redirect URI, PKCE challenge, workspace, scopes)
 * is frozen here at approval time.
 */
@Entity
@Table(name = "oauth_auth_codes")
public class OAuthAuthCode {
    @Id
    @Column(name = "code_hash", nullable = false, updatable = false, length = 64)
    private String codeHash;

    @Column(name = "client_id", nullable = false, updatable = false, length = 64)
    private String clientId;

    @Column(name = "user_id", nullable = false, updatable = false, length = 36)
    private String userId;

    @Column(name = "org_id", nullable = false, updatable = false, length = 36)
    private String orgId;

    @Column(nullable = false, updatable = false, length = 1000)
    private String scopes;

    @Column(name = "redirect_uri", nullable = false, updatable = false, length = 600)
    private String redirectUri;

    @Column(name = "code_challenge", nullable = false, updatable = false, length = 128)
    private String codeChallenge;

    @Column(updatable = false, length = 300)
    private String resource;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private LocalDateTime expiresAt;

    @Column(name = "used_at")
    private LocalDateTime usedAt;

    @Column(name = "issued_token_id", length = 36)
    private String issuedTokenId;

    public OAuthAuthCode() {
    }

    public OAuthAuthCode(String codeHash, String clientId, String userId, String orgId, String scopes,
            String redirectUri, String codeChallenge, String resource, LocalDateTime expiresAt) {
        this.codeHash = codeHash;
        this.clientId = clientId;
        this.userId = userId;
        this.orgId = orgId;
        this.scopes = scopes;
        this.redirectUri = redirectUri;
        this.codeChallenge = codeChallenge;
        this.resource = resource;
        this.expiresAt = expiresAt;
    }

    public String getCodeHash() { return codeHash; }
    public String getClientId() { return clientId; }
    public String getUserId() { return userId; }
    public String getOrgId() { return orgId; }
    public String getScopes() { return scopes; }
    public String getRedirectUri() { return redirectUri; }
    public String getCodeChallenge() { return codeChallenge; }
    public String getResource() { return resource; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public LocalDateTime getUsedAt() { return usedAt; }
    public String getIssuedTokenId() { return issuedTokenId; }
    // No setters on purpose: used_at and issued_token_id are written only by the repository's
    // atomic update queries. Mutating this entity would make Hibernate write every column back.
}
