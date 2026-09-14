package com.scisketch.render.service;

import com.scisketch.render.modal.RevokedToken;
import com.scisketch.render.repository.RevokedTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * Per-token revocation, distinct from {@code Users.sessionVersion} (a global
 * "kill every session this user holds" counter used by logout) -- this
 * revokes exactly one {@code jti} without touching any other open tab or
 * device. See {@link com.scisketch.render.modal.RevokedToken}'s doc for the
 * full picture (who writes it, who checks it, who purges it).
 */
@Service
public class RevokedTokenService {
    private final RevokedTokenRepository revokedTokenRepository;

    @Value("${auth.jwt.ttl-hours:12}")
    private long ttlHours;

    public RevokedTokenService(RevokedTokenRepository revokedTokenRepository) {
        this.revokedTokenRepository = revokedTokenRepository;
    }

    /** No-ops for null -- a token minted before the {@code jti} claim existed
     * has nothing to key a revocation row on, and was never going to be
     * checked against this table anyway (see {@link #isRevoked}). */
    public void revoke(String jti) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        RevokedToken revoked = new RevokedToken();
        revoked.setId(jti);
        revoked.setRevokedAt(now);
        // An upper bound, not the token's real exp claim -- see RevokedToken's doc.
        revoked.setExpiresAt(now.plusHours(ttlHours));
        revokedTokenRepository.save(revoked);
    }

    public boolean isRevoked(String jti) {
        return jti != null && !jti.isBlank() && revokedTokenRepository.existsById(jti);
    }
}
