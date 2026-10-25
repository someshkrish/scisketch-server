package com.scisketch.render.repository;

import com.scisketch.render.modal.OAuthClient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface OAuthClientRepository extends JpaRepository<OAuthClient, String> {
    long countByRegistration(String registration);

    /** Other self-registered clients with this name; the caller narrows to the ones that are the same app. */
    List<OAuthClient> findByRegistrationAndClientNameIgnoreCaseAndClientIdNot(String registration, String clientName, String clientId);

    /** Self-registered clients nobody ever approved: registration is open, so these must not pile up. */
    @Modifying
    @Query("delete from OAuthClient c where c.registration = 'DYNAMIC' and c.lastUsedAt is null and c.createdAt < :cutoff")
    int deleteUnusedDynamicBefore(@Param("cutoff") LocalDateTime cutoff);
}
