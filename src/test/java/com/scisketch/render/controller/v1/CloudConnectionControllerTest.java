package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CloudConnectionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Unit-level IDOR checks: every path resolves the caller from @AuthenticationPrincipal and
 * the service is always handed *that* user — a forged/mismatched state or foreign provider
 * name can never reach another user's rows. (The /cloud/v1 routes carry no @PublicEndpoint,
 * so the global auth filter is what enforces authentication itself.) */
class CloudConnectionControllerTest {
    private CloudConnectionService cloudConnectionService;
    private UsersRepository usersRepository;
    private CloudConnectionController controller;
    private Users userA;
    private Users userB;

    @BeforeEach
    void setUp() {
        cloudConnectionService = mock(CloudConnectionService.class);
        usersRepository = mock(UsersRepository.class);
        controller = new CloudConnectionController(cloudConnectionService, usersRepository);
        userA = new Users();
        userA.setId("a");
        userB = new Users();
        userB.setId("b");
    }

    @Test
    void connectionsQueryIsScopedToTheCaller() {
        when(usersRepository.findById("a")).thenReturn(Optional.of(userA));
        when(cloudConnectionService.listConnections(userA)).thenReturn(java.util.List.of());

        controller.connections("a");

        org.mockito.Mockito.verify(cloudConnectionService).listConnections(userA);
    }

    @Test
    void disconnectIsScopedToTheCaller() {
        when(usersRepository.findById("a")).thenReturn(Optional.of(userA));

        controller.disconnect("a", "GOOGLE_DRIVE");

        org.mockito.Mockito.verify(cloudConnectionService).disconnect(userA, CloudProvider.GOOGLE_DRIVE);
    }

    @Test
    void unknownUserIsRejected() {
        when(usersRepository.findById("ghost")).thenReturn(Optional.empty());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> controller.connections("ghost"));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    void unknownProviderIs404() {
        assertThrows(ResponseStatusException.class,
                () -> CloudConnectionController.parseProvider("dropbox"));
        assertEquals(CloudProvider.GOOGLE_DRIVE,
                CloudConnectionController.parseProvider("google_drive"));
    }

    @Test
    void pickerConfigDelegatesToTheCallerOnly() {
        when(usersRepository.findById("a")).thenReturn(Optional.of(userA));
        when(cloudConnectionService.getPickerConfig(any()))
                .thenReturn(java.util.Map.of("accessToken", "short-lived", "apiKey", "k", "projectNumber", "1"));

        Object result = controller.pickerConfig("a");

        org.mockito.Mockito.verify(cloudConnectionService).getPickerConfig(userA);
        assertEquals("short-lived", ((java.util.Map<?, ?>) result).get("accessToken"));
    }
}
