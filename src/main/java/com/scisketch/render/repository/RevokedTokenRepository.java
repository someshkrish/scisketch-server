package com.scisketch.render.repository;

import com.scisketch.render.modal.RevokedToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface RevokedTokenRepository extends JpaRepository<RevokedToken, String> {
    /** Purges rows past their own expiry -- see RevokedTokenCleanupService. */
    void deleteByExpiresAtBefore(LocalDateTime cutoff);
}
