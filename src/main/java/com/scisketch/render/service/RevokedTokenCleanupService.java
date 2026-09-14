package com.scisketch.render.service;

import com.scisketch.render.repository.RevokedTokenRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.logging.Logger;

/**
 * Purges revoked-token rows once past their own {@code expiresAt} -- the
 * token they name can never be presented again after that point regardless
 * (JWTs are rejected on expiry independently, see SecurityFilter), so the
 * revocation row has nothing left to protect against. Same
 * @Scheduled(fixedDelay=...) shape as ExportCleanupService.
 */
@Service
public class RevokedTokenCleanupService {
    private static final Logger LOGGER = Logger.getLogger(RevokedTokenCleanupService.class.getName());

    private final RevokedTokenRepository revokedTokenRepository;

    public RevokedTokenCleanupService(RevokedTokenRepository revokedTokenRepository) {
        this.revokedTokenRepository = revokedTokenRepository;
    }

    @Scheduled(fixedDelay = 60 * 60 * 1000)
    public void cleanupExpiredRevocations() {
        try {
            revokedTokenRepository.deleteByExpiresAtBefore(LocalDateTime.now());
        } catch (Exception e) {
            LOGGER.warning("Failed to clean up expired revoked-token rows: " + e.getMessage());
        }
    }
}
