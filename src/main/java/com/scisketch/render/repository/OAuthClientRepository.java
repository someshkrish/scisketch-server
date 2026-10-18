package com.scisketch.render.repository;

import com.scisketch.render.modal.OAuthClient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

@Repository
public interface OAuthClientRepository extends JpaRepository<OAuthClient, String> {
    long countByRegistration(String registration);

    /** Self-registered clients nobody ever approved: registration is open, so these must not pile up. */
    @Modifying
    @Query("delete from OAuthClient c where c.registration = 'DYNAMIC' and c.lastUsedAt is null and c.createdAt < :cutoff")
    int deleteUnusedDynamicBefore(@Param("cutoff") LocalDateTime cutoff);
}
