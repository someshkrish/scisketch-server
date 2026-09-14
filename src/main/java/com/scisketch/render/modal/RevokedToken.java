package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * One JWT's {@code jti} claim, marked unusable before its natural expiry --
 * unlike {@code Users.sessionVersion} (a blunt, global "log out every session
 * this user holds" counter, used by {@code AuthService.logout}), this revokes
 * exactly one token without touching any other tab/device's session. Written
 * by {@code RevokedTokenService.revoke} (workspace switch: the token
 * presented in that request is superseded and should stop working), checked
 * by {@code SecurityFilter} on every request, and purged well after its own
 * {@code expiresAt} by {@code RevokedTokenCleanupService} -- a revoked token
 * past its own expiry can never be presented again anyway, so there's nothing
 * left to protect against by keeping the row.
 */
@Entity
@Table(name = "revoked_tokens")
public class RevokedToken {
    /** The JWT's {@code jti} claim -- see JwtCookieService.createToken. */
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "revoked_at", nullable = false)
    private LocalDateTime revokedAt;

    /** An upper bound on the token's own {@code exp} claim (now + the configured
     * JWT TTL) -- not re-derived from the token itself, so revocation never
     * needs to re-decode it. Safe to purge the row once this passes. */
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public LocalDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(LocalDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(LocalDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }
}
