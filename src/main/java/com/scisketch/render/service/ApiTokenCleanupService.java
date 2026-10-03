package com.scisketch.render.service;

import com.scisketch.render.repository.ApiTokenAuditRepository;
import com.scisketch.render.repository.ApiTokenRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.logging.Logger;

/** Purges long-expired tokens and audit rows past retention. Same shape as RevokedTokenCleanupService. */
@Service
public class ApiTokenCleanupService {
    private static final Logger LOGGER = Logger.getLogger(ApiTokenCleanupService.class.getName());
    static final int AUDIT_RETENTION_DAYS = 90;
    /** Expired tokens linger a while so "my token stopped working" is still explainable in the UI. */
    static final int EXPIRED_TOKEN_GRACE_DAYS = 30;

    private final ApiTokenRepository apiTokenRepository;
    private final ApiTokenAuditRepository auditRepository;

    public ApiTokenCleanupService(ApiTokenRepository apiTokenRepository, ApiTokenAuditRepository auditRepository) {
        this.apiTokenRepository = apiTokenRepository;
        this.auditRepository = auditRepository;
    }

    @Scheduled(fixedDelay = 6 * 60 * 60 * 1000)
    @Transactional
    public void cleanup() {
        try {
            LocalDateTime now = LocalDateTime.now();
            apiTokenRepository.deleteByExpiresAtBefore(now.minusDays(EXPIRED_TOKEN_GRACE_DAYS));
            auditRepository.deleteByOccurredAtBefore(now.minusDays(AUDIT_RETENTION_DAYS));
        } catch (Exception e) {
            LOGGER.warning("Failed to clean up API tokens/audit: " + e.getMessage());
        }
    }
}
