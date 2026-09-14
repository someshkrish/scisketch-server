package com.scisketch.render.repository;

import com.scisketch.render.modal.Notification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, String> {
    Page<Notification> findByRecipient_IdOrderByCreatedAtDesc(String recipientId, Pageable pageable);

    long countByRecipient_IdAndReadAtIsNull(String recipientId);

    /** Every notification that fanned out from the same join request (one per
     * OWNER/ADMIN it was shown to) — resolved together the moment any one of
     * them decides it, so a second admin never sees a dead action button. */
    List<Notification> findByRelatedEntityTypeAndRelatedEntityId(String relatedEntityType, String relatedEntityId);

    @Modifying
    @Query("UPDATE Notification n SET n.readAt = :now WHERE n.recipient.id = :recipientId AND n.readAt IS NULL")
    int markAllRead(@Param("recipientId") String recipientId, @Param("now") LocalDateTime now);
}
