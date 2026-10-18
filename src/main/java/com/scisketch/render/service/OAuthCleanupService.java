package com.scisketch.render.service;

import com.scisketch.render.repository.ApiTokenRepository;
import com.scisketch.render.repository.OAuthAuthCodeRepository;
import com.scisketch.render.repository.OAuthClientRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.logging.Logger;

/**
 * Keeps the OAuth tables small: dead authorization codes, dead connections, and self-registered
 * clients that nobody ever approved (registration is open to anyone, so they must not pile up).
 */
@Service
public class OAuthCleanupService {
    private static final Logger LOGGER = Logger.getLogger(OAuthCleanupService.class.getName());
    static final int UNUSED_CLIENT_DAYS = 7;
    /** Dead connections stay listed a while so "my app stopped working" is still explainable. */
    static final int DEAD_GRANT_GRACE_DAYS = 30;

    private final OAuthAuthCodeRepository codes;
    private final OAuthClientRepository clients;
    private final ApiTokenRepository tokens;

    public OAuthCleanupService(OAuthAuthCodeRepository codes, OAuthClientRepository clients, ApiTokenRepository tokens) {
        this.codes = codes;
        this.clients = clients;
        this.tokens = tokens;
    }

    @Scheduled(fixedDelay = 60 * 60 * 1000)
    @Transactional
    public void cleanup() {
        try {
            LocalDateTime now = LocalDateTime.now();
            codes.deleteExpiredBefore(now.minusDays(1));
            tokens.deleteDeadOAuthGrants(now.minusDays(DEAD_GRANT_GRACE_DAYS));
            clients.deleteUnusedDynamicBefore(now.minusDays(UNUSED_CLIENT_DAYS));
        } catch (Exception e) {
            LOGGER.warning("Failed to clean up OAuth data: " + e.getMessage());
        }
    }
}
