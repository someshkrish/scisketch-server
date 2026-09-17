package com.scisketch.render.service;

import com.scisketch.render.modal.Notification;
import com.scisketch.render.modal.NotificationType;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    private NotificationRepository notificationRepository;
    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationRepository = mock(NotificationRepository.class);
        notificationService = new NotificationService(notificationRepository);
        when(notificationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void createBuildsANotificationWithAllFieldsSet() {
        Users recipient = new Users();
        recipient.setId("u1");
        Organization org = new Organization();
        org.setId("acme");

        Notification n = notificationService.create(recipient, NotificationType.ORG_JOIN_REQUEST,
                Map.of("requesterName", "Ada", "orgName", "Acme Labs"), org, "JOIN_REQUEST", "req1");

        assertEquals(recipient, n.getRecipient());
        assertEquals(NotificationType.ORG_JOIN_REQUEST, n.getType());
        assertEquals(Map.of("requesterName", "Ada", "orgName", "Acme Labs"), n.getParamsMap());
        assertEquals(org, n.getRelatedOrg());
        assertEquals("JOIN_REQUEST", n.getRelatedEntityType());
        assertEquals("req1", n.getRelatedEntityId());
        assertNotNull(n.getCreatedAt());
        assertNull(n.getReadAt());
        assertNull(n.getResolvedAt());
    }

    @Test
    void resolveByRelatedEntityMarksEveryFannedOutCopyResolved() {
        Notification a = new Notification();
        Notification b = new Notification();
        when(notificationRepository.findByRelatedEntityTypeAndRelatedEntityId("JOIN_REQUEST", "req1"))
                .thenReturn(List.of(a, b));

        notificationService.resolveByRelatedEntity("JOIN_REQUEST", "req1");

        assertNotNull(a.getResolvedAt());
        assertNotNull(b.getResolvedAt());
        verify(notificationRepository).saveAll(List.of(a, b));
    }

    @Test
    void feedDelegatesToRecipientScopedNewestFirstQuery() {
        Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        Page<Notification> page = new PageImpl<>(List.of(new Notification()));
        when(notificationRepository.findByRecipient_IdOrderByCreatedAtDesc("u1", pageable)).thenReturn(page);

        assertEquals(page, notificationService.feed("u1", pageable));
    }

    @Test
    void unreadCountAndMarkAllReadDelegateToTheRepository() {
        when(notificationRepository.countByRecipient_IdAndReadAtIsNull("u1")).thenReturn(3L);
        assertEquals(3L, notificationService.unreadCount("u1"));

        notificationService.markAllRead("u1");
        verify(notificationRepository).markAllRead(eq("u1"), any(LocalDateTime.class));
    }
}
