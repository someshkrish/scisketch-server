package com.scisketch.render.repository;

import com.scisketch.render.modal.ApiToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ApiTokenRepository extends JpaRepository<ApiToken, String> {
    Optional<ApiToken> findByTokenHash(String tokenHash);

    List<ApiToken> findByUser_IdAndRevokedAtIsNullOrderByCreatedAtDesc(String userId);

    /** Personal access tokens or approved apps, newest first (Account settings lists them separately). */
    List<ApiToken> findByUser_IdAndKindAndRevokedAtIsNullOrderByCreatedAtDesc(String userId, String kind);

    Optional<ApiToken> findByIdAndUser_Id(String id, String userId);

    long countByUser_IdAndRevokedAtIsNullAndExpiresAtAfter(String userId, LocalDateTime now);

    /** The 20-token cap applies to hand-made tokens only; approved apps do not use it up. */
    long countByUser_IdAndKindAndRevokedAtIsNullAndExpiresAtAfter(String userId, String kind, LocalDateTime now);

    /** Locked read for refresh-token rotation, so two concurrent refreshes cannot both win. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ApiToken t where t.refreshHash = :hash")
    Optional<ApiToken> findByRefreshHashForUpdate(@Param("hash") String hash);

    @Query("select t from ApiToken t where t.prevRefreshHash = :hash")
    Optional<ApiToken> findByPrevRefreshHash(@Param("hash") String hash);

    @Modifying
    @Query("update ApiToken t set t.revokedAt = :now where t.user.id = :userId and t.clientId = :clientId "
            + "and t.org.id = :orgId and t.kind = 'OAUTH' and t.revokedAt is null")
    int revokeGrants(@Param("userId") String userId, @Param("clientId") String clientId,
            @Param("orgId") String orgId, @Param("now") LocalDateTime now);

    /** Same as {@link #revokeGrants} for several client ids at once (an app that re-registered itself). */
    @Modifying
    @Query("update ApiToken t set t.revokedAt = :now where t.user.id = :userId and t.clientId in :clientIds "
            + "and t.org.id = :orgId and t.kind = 'OAUTH' and t.revokedAt is null")
    int revokeGrantsForClients(@Param("userId") String userId, @Param("clientIds") Collection<String> clientIds,
            @Param("orgId") String orgId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("update ApiToken t set t.revokedAt = :now where t.user.id = :userId and t.revokedAt is null")
    int revokeAllForUser(@Param("userId") String userId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("update ApiToken t set t.lastUsedAt = :now, t.lastUsedIp = :ip where t.id = :id")
    void touch(@Param("id") String id, @Param("now") LocalDateTime now, @Param("ip") String ip);

    /** Hand-made tokens only: an OAuth row's expires_at is its (hourly) access token, not the grant. */
    @Modifying
    @Query("delete from ApiToken t where t.kind <> 'OAUTH' and t.expiresAt < :cutoff")
    void deleteByExpiresAtBefore(@Param("cutoff") LocalDateTime cutoff);

    /** OAuth grants go once their refresh token has been dead (expired or revoked) past the grace period. */
    @Modifying
    @Query("delete from ApiToken t where t.kind = 'OAUTH' and "
            + "(t.refreshExpiresAt < :cutoff or (t.revokedAt is not null and t.revokedAt < :cutoff))")
    void deleteDeadOAuthGrants(@Param("cutoff") LocalDateTime cutoff);
}
