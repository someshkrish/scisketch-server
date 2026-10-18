package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * A personal access token for a non-browser client (the MCP server). Only the SHA-256 of the
 * secret is stored -- see {@code ApiTokenService}. Pinned to one org for its whole life, and
 * carries an explicit scope list that can only ever narrow what its owner could already do.
 */
@Entity
@Table(name = "api_tokens")
public class ApiToken {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private Users user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "org_id", nullable = false, updatable = false)
    private Organization org;

    @Column(nullable = false, length = 60)
    private String name;

    // Updatable: an OAuth refresh swaps in a new access token on the same row (grant).
    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    /** First few characters of the secret, shown in the UI so a token can be told apart. */
    @Column(name = "token_prefix", nullable = false, length = 16)
    private String tokenPrefix;

    /** Space-separated scope strings (OAuth {@code scope} style). Use {@link #getScopeSet()}. */
    @Column(nullable = false, length = 1000)
    private String scopes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @Column(name = "last_used_ip", length = 64)
    private String lastUsedIp;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    /** {@link #KIND_PAT} (created by hand in Account settings) or {@link #KIND_OAUTH} (an approved app). */
    @Column(nullable = false, length = 10)
    private String kind = KIND_PAT;

    /** OAuth only: the app this grant belongs to. */
    @Column(name = "client_id", length = 64)
    private String clientId;

    /** OAuth only: SHA-256 of the current refresh token, plus the one it replaced (replay detection). */
    @Column(name = "refresh_hash", length = 64)
    private String refreshHash;

    @Column(name = "prev_refresh_hash", length = 64)
    private String prevRefreshHash;

    @Column(name = "refresh_expires_at")
    private LocalDateTime refreshExpiresAt;

    @Column(name = "refresh_rotated_at")
    private LocalDateTime refreshRotatedAt;

    public static final String KIND_PAT = "PAT";
    public static final String KIND_OAUTH = "OAUTH";

    @PrePersist
    void onCreate() {
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public boolean isActive(LocalDateTime now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    public Set<String> getScopeSet() {
        Set<String> out = new LinkedHashSet<>();
        if (scopes != null && !scopes.isBlank()) {
            out.addAll(Arrays.asList(scopes.trim().split("\\s+")));
        }
        return out;
    }

    public void setScopeSet(Set<String> scopeSet) {
        this.scopes = String.join(" ", scopeSet);
    }

    public String getId() { return id; }
    public Users getUser() { return user; }
    public void setUser(Users user) { this.user = user; }
    public Organization getOrg() { return org; }
    public void setOrg(Organization org) { this.org = org; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }
    public String getTokenPrefix() { return tokenPrefix; }
    public void setTokenPrefix(String tokenPrefix) { this.tokenPrefix = tokenPrefix; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public LocalDateTime getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(LocalDateTime lastUsedAt) { this.lastUsedAt = lastUsedAt; }
    public String getLastUsedIp() { return lastUsedIp; }
    public void setLastUsedIp(String lastUsedIp) { this.lastUsedIp = lastUsedIp; }
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public void setRevokedAt(LocalDateTime revokedAt) { this.revokedAt = revokedAt; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public boolean isOAuth() { return KIND_OAUTH.equals(kind); }
    public String getClientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }
    public String getRefreshHash() { return refreshHash; }
    public void setRefreshHash(String refreshHash) { this.refreshHash = refreshHash; }
    public String getPrevRefreshHash() { return prevRefreshHash; }
    public void setPrevRefreshHash(String prevRefreshHash) { this.prevRefreshHash = prevRefreshHash; }
    public LocalDateTime getRefreshExpiresAt() { return refreshExpiresAt; }
    public void setRefreshExpiresAt(LocalDateTime refreshExpiresAt) { this.refreshExpiresAt = refreshExpiresAt; }
    public LocalDateTime getRefreshRotatedAt() { return refreshRotatedAt; }
    public void setRefreshRotatedAt(LocalDateTime refreshRotatedAt) { this.refreshRotatedAt = refreshRotatedAt; }
}
