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
    private com.scisketch.render.service.CloudFolderService cloudFolderService;
    private CloudConnectionController controller;
    private Users userA;
    private Users userB;

    @BeforeEach
    void setUp() {
        cloudConnectionService = mock(CloudConnectionService.class);
        usersRepository = mock(UsersRepository.class);
        cloudFolderService = mock(com.scisketch.render.service.CloudFolderService.class);
        controller = new CloudConnectionController(cloudConnectionService, usersRepository, cloudFolderService);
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

    @Test
    void onedriveFoldersAreListedForTheCallerOnly() {
        when(usersRepository.findById("a")).thenReturn(java.util.Optional.of(userA));
        var listing = new com.scisketch.render.service.cloud.CloudFolderListing(
                new com.scisketch.render.service.cloud.CloudFolder("root", "root"),
                java.util.List.of(new com.scisketch.render.service.cloud.CloudFolder("f1", "Papers")));
        when(cloudFolderService.list(userA, com.scisketch.render.modal.CloudProvider.ONEDRIVE, null)).thenReturn(listing);

        var resp = controller.onedriveFolders("a", null);

        org.junit.jupiter.api.Assertions.assertEquals(200, resp.getStatusCode().value());
        org.junit.jupiter.api.Assertions.assertSame(listing, resp.getBody());
        org.mockito.Mockito.verify(cloudFolderService, org.mockito.Mockito.never())
                .list(org.mockito.ArgumentMatchers.eq(userB), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void onedriveFolderErrorsCarryTheirCode() {
        when(usersRepository.findById("a")).thenReturn(java.util.Optional.of(userA));
        when(cloudFolderService.list(userA, com.scisketch.render.modal.CloudProvider.ONEDRIVE, "bad"))
                .thenThrow(new com.scisketch.render.service.CloudRequestException(400, "CLOUD_FOLDER_INVALID", "Invalid folder"));

        var resp = controller.onedriveFolders("a", "bad");

        org.junit.jupiter.api.Assertions.assertEquals(400, resp.getStatusCode().value());
        org.junit.jupiter.api.Assertions.assertEquals("CLOUD_FOLDER_INVALID", ((java.util.Map<?, ?>) resp.getBody()).get("code"));
    }

    @Test
    void folderCreationIsScopedToTheCallerAndReturnsTheNewFolder() {
        when(usersRepository.findById("a")).thenReturn(java.util.Optional.of(userA));
        var created = new com.scisketch.render.service.cloud.CloudFolder("nf", "SciSketch");
        when(cloudFolderService.create(userA, com.scisketch.render.modal.CloudProvider.GOOGLE_DRIVE, null, "SciSketch")).thenReturn(created);

        var resp = controller.googleCreateFolder("a", java.util.Map.of("name", "SciSketch"));

        org.junit.jupiter.api.Assertions.assertEquals(200, resp.getStatusCode().value());
        org.junit.jupiter.api.Assertions.assertSame(created, resp.getBody());
    }

    @Test
    void folderCreationErrorsCarryTheirCode() {
        when(usersRepository.findById("a")).thenReturn(java.util.Optional.of(userA));
        when(cloudFolderService.create(userA, com.scisketch.render.modal.CloudProvider.ONEDRIVE, null, " "))
                .thenThrow(new com.scisketch.render.service.CloudRequestException(400, "CLOUD_FOLDER_NAME_INVALID", "Enter a folder name"));

        var resp = controller.onedriveCreateFolder("a", java.util.Map.of("name", " "));

        org.junit.jupiter.api.Assertions.assertEquals("CLOUD_FOLDER_NAME_INVALID", ((java.util.Map<?, ?>) resp.getBody()).get("code"));
    }

    @Test
    void slidesProviderPreferenceIsSetForTheCallerAndRejectsUnknownProviders() {
        when(usersRepository.findById("a")).thenReturn(java.util.Optional.of(userA));

        var ok = controller.setSlidesProvider("a", java.util.Map.of("provider", "onedrive"));
        org.junit.jupiter.api.Assertions.assertEquals(200, ok.getStatusCode().value());
        org.mockito.Mockito.verify(cloudConnectionService).setSlidesProvider(userA, com.scisketch.render.modal.CloudProvider.ONEDRIVE);

        var bad = controller.setSlidesProvider("a", java.util.Map.of("provider", "dropbox"));
        org.junit.jupiter.api.Assertions.assertEquals(400, bad.getStatusCode().value());
    }

    @Test
    void slidesProviderPreferenceNeedsAConnection() {
        when(usersRepository.findById("a")).thenReturn(java.util.Optional.of(userA));
        org.mockito.Mockito.doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "CLOUD_NOT_CONNECTED"))
                .when(cloudConnectionService).setSlidesProvider(userA, com.scisketch.render.modal.CloudProvider.GOOGLE_DRIVE);

        var resp = controller.setSlidesProvider("a", java.util.Map.of("provider", "GOOGLE_DRIVE"));

        org.junit.jupiter.api.Assertions.assertEquals(409, resp.getStatusCode().value());
        org.junit.jupiter.api.Assertions.assertEquals("CLOUD_NOT_CONNECTED", ((java.util.Map<?, ?>) resp.getBody()).get("code"));
    }
}
