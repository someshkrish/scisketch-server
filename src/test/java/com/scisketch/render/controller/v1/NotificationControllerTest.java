package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.Notification;
import com.scisketch.render.modal.NotificationType;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationControllerTest {

    private NotificationService notificationService;
    private NotificationController controller;

    @BeforeEach
    void setUp() {
        notificationService = mock(NotificationService.class);
        controller = new NotificationController(notificationService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void feedMapsEachNotificationScopedToTheCaller() {
        Notification n = new Notification();
        n.setId("n1");
        n.setType(NotificationType.ORG_JOIN_REQUEST);
        n.setParamsMap(Map.of("requesterName", "Ada", "orgName", "Acme Labs"));
        Organization org = new Organization();
        org.setId("acme");
        n.setRelatedOrg(org);
        n.setRelatedEntityType("JOIN_REQUEST");
        n.setRelatedEntityId("req1");
        n.setCreatedAt(LocalDateTime.now());

        when(notificationService.feed(eq("u1"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(n)));

        ResponseEntity<?> resp = controller.feed("u1", 0, 20);

        Page<Map<String, Object>> body = (Page<Map<String, Object>>) resp.getBody();
        Map<String, Object> dto = body.getContent().get(0);
        assertEquals("n1", dto.get("id"));
        assertEquals("ORG_JOIN_REQUEST", dto.get("type"));
        assertEquals("acme", dto.get("relatedOrgId"));
        assertEquals(Map.of("requesterName", "Ada", "orgName", "Acme Labs"), dto.get("params"));
        assertEquals(false, dto.get("read"));
        assertEquals(false, dto.get("resolved"));
    }

    @Test
    void unreadCountReturnsTheCallersOwnCount() {
        when(notificationService.unreadCount("u1")).thenReturn(4L);

        ResponseEntity<?> resp = controller.unreadCount("u1");

        assertEquals(Map.of("count", 4L), resp.getBody());
    }

    @Test
    void markAllReadDelegatesForTheCaller() {
        controller.markAllRead("u1");

        verify(notificationService).markAllRead("u1");
    }
}
