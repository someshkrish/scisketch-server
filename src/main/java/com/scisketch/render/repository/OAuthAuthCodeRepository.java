package com.scisketch.render.repository;

import com.scisketch.render.modal.OAuthAuthCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface OAuthAuthCodeRepository extends JpaRepository<OAuthAuthCode, String> {
    /** Atomically claims a code. Returns 1 for the one caller that wins, 0 for any replay or race. */
    @Modifying
    @Query("update OAuthAuthCode c set c.usedAt = :now where c.codeHash = :hash and c.usedAt is null")
    int markUsed(@Param("hash") String hash, @Param("now") LocalDateTime now);

    @Modifying
    @Query("update OAuthAuthCode c set c.issuedTokenId = :tokenId where c.codeHash = :hash")
    int setIssuedToken(@Param("hash") String hash, @Param("tokenId") String tokenId);

    @Modifying
    @Query("delete from OAuthAuthCode c where c.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") LocalDateTime cutoff);
}
