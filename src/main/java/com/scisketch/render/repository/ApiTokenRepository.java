package com.scisketch.render.repository;

import com.scisketch.render.modal.ApiToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ApiTokenRepository extends JpaRepository<ApiToken, String> {
    Optional<ApiToken> findByTokenHash(String tokenHash);

    List<ApiToken> findByUser_IdAndRevokedAtIsNullOrderByCreatedAtDesc(String userId);

    Optional<ApiToken> findByIdAndUser_Id(String id, String userId);

    long countByUser_IdAndRevokedAtIsNullAndExpiresAtAfter(String userId, LocalDateTime now);

    @Modifying
    @Query("update ApiToken t set t.revokedAt = :now where t.user.id = :userId and t.revokedAt is null")
    int revokeAllForUser(@Param("userId") String userId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("update ApiToken t set t.lastUsedAt = :now, t.lastUsedIp = :ip where t.id = :id")
    void touch(@Param("id") String id, @Param("now") LocalDateTime now, @Param("ip") String ip);

    void deleteByExpiresAtBefore(LocalDateTime cutoff);
}
