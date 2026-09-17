package com.scisketch.render.service;

import com.scisketch.render.modal.Notification;
import com.scisketch.render.modal.NotificationType;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.NotificationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * The per-user notification inbox. One notification can fan out to several
 * recipients sharing the same {@code relatedEntityType}/{@code relatedEntityId}
 * (e.g. one row per OWNER/ADMIN for a single join request) — {@link #resolveByRelatedEntity}
 * resolves the underlying thing once for all of them, see {@link InvitationService}.
 */
@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;

    public NotificationService(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    public Notification create(Users recipient, NotificationType type, Map<String, String> params, Organization relatedOrg,
            String relatedEntityType, String relatedEntityId) {
        Notification notification = new Notification();
        notification.setRecipient(recipient);
        notification.setType(type);
        notification.setParamsMap(params);
        notification.setRelatedOrg(relatedOrg);
        notification.setRelatedEntityType(relatedEntityType);
        notification.setRelatedEntityId(relatedEntityId);
        notification.setCreatedAt(LocalDateTime.now());
        return notificationRepository.save(notification);
    }

    /** Marks every notification sharing this related entity as resolved — called
     * once a join request (or any future actionable entity) is actually decided,
     * so every recipient it fanned out to stops seeing a dead action button. */
    public void resolveByRelatedEntity(String relatedEntityType, String relatedEntityId) {
        List<Notification> notifications =
                notificationRepository.findByRelatedEntityTypeAndRelatedEntityId(relatedEntityType, relatedEntityId);
        LocalDateTime now = LocalDateTime.now();
        notifications.forEach(n -> n.setResolvedAt(now));
        notificationRepository.saveAll(notifications);
    }

    public Page<Notification> feed(String recipientId, Pageable pageable) {
        return notificationRepository.findByRecipient_IdOrderByCreatedAtDesc(recipientId, pageable);
    }

    public long unreadCount(String recipientId) {
        return notificationRepository.countByRecipient_IdAndReadAtIsNull(recipientId);
    }

    /** {@code @Modifying} bulk-update queries need an active transaction to run in --
     * without this, Hibernate throws TransactionRequiredException (a real 500 this
     * hit in practice, not a hypothetical). */
    @Transactional
    public void markAllRead(String recipientId) {
        notificationRepository.markAllRead(recipientId, LocalDateTime.now());
    }
}
