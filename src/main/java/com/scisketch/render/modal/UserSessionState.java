package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/**
 * Session-revocation state, split out of {@link Users} (same shared-PK 1:1
 * shape as {@link Password}/password_credentials) so the high-churn write
 * this backs -- every logout bumps it -- never touches the users row itself.
 *
 * {@code sessionVersion} is a global "kill every token this user holds"
 * counter: stamped into every JWT at mint time (JwtCookieService.createToken),
 * bumped by exactly 1 on {@code AuthService.logout}, and compared against the
 * live value on every request (SecurityFilter) -- a mismatch means the token
 * was minted before the user's most recent logout, so it's rejected. Distinct
 * from the per-token {@link RevokedToken}/{@code jti} mechanism, which kills
 * one specific token (workspace switch) without touching this counter or any
 * other session the user holds.
 *
 * A row is created for every user at signup (both {@code
 * AuthService.registerManualAccount} and the OAuth path in {@code
 * providerLogin}) -- reads that find no row (a data-integrity bug, not an
 * expected state) fail closed rather than defaulting to a permissive value.
 */
@Entity
@Table(name = "user_session_state")
public class UserSessionState {
    @Id
    @Column(name = "user_id", nullable = false, updatable = false, length = 36)
    private String userId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    @Column(name = "session_version", nullable = false)
    private Integer sessionVersion = 0;

    public UserSessionState() {
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public Users getUser() {
        return user;
    }

    public void setUser(Users user) {
        this.user = user;
    }

    public Integer getSessionVersion() {
        return sessionVersion;
    }

    public void setSessionVersion(Integer sessionVersion) {
        this.sessionVersion = sessionVersion;
    }
}
