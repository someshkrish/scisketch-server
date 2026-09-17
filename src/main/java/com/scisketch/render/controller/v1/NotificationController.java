package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.Notification;
import com.scisketch.render.service.NotificationService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * The caller's own notification inbox — every endpoint here is implicitly
 * scoped to {@code @AuthenticationPrincipal}, never to a path-supplied user
 * id, so there's no cross-user access surface to guard against.
 */
@RestController
@RequestMapping("/notifications/v1")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping("/me")
    public ResponseEntity<?> feed(
            @AuthenticationPrincipal String userId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Notification> notifications = notificationService.feed(userId, pageable);
        return ResponseEntity.ok(notifications.map(this::notificationDto));
    }

    @GetMapping("/me/unread-count")
    public ResponseEntity<?> unreadCount(@AuthenticationPrincipal String userId) {
        return ResponseEntity.ok(Map.of("count", notificationService.unreadCount(userId)));
    }

    /** Marks every currently-unread notification as read — called when the
     * client opens the notification panel, not per item (see the design notes
     * in DOCUMENTATION.md §11: read is "seen", not tied to acting on it). */
    @PostMapping("/me/mark-read")
    public ResponseEntity<?> markAllRead(@AuthenticationPrincipal String userId) {
        notificationService.markAllRead(userId);
        return ResponseEntity.ok(Map.of("success", true));
    }

    private Map<String, Object> notificationDto(Notification n) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("id", n.getId());
        dto.put("type", n.getType().name());
        dto.put("params", n.getParamsMap());
        dto.put("relatedOrgId", n.getRelatedOrg() != null ? n.getRelatedOrg().getId() : null);
        dto.put("relatedEntityType", n.getRelatedEntityType());
        dto.put("relatedEntityId", n.getRelatedEntityId());
        dto.put("createdAt", n.getCreatedAt().toString());
        dto.put("read", n.getReadAt() != null);
        dto.put("resolved", n.getResolvedAt() != null);
        return dto;
    }
}
