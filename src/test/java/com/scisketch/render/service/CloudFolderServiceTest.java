package com.scisketch.render.service;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.Users;
import com.scisketch.render.service.cloud.CloudFolder;
import com.scisketch.render.service.cloud.CloudFolderListing;
import com.scisketch.render.service.cloud.CloudFolderNotFoundException;
import com.scisketch.render.service.cloud.CloudStorageProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CloudFolderServiceTest {
    private CloudConnectionService connections;
    private CloudStorageProvider onedrive;
    private CloudFolderService service;
    private final Users user = new Users();

    @BeforeEach
    void setUp() {
        connections = mock(CloudConnectionService.class);
        onedrive = mock(CloudStorageProvider.class);
        when(onedrive.provider()).thenReturn(CloudProvider.ONEDRIVE);
        service = new CloudFolderService(connections, List.of(onedrive));
        user.setId("u1");
        when(connections.getValidAccessToken(user, CloudProvider.ONEDRIVE)).thenReturn("tok");
    }

    @Test
    void listsWithTheCallersOwnTokenAndTreatsBlankAsRoot() {
        CloudFolderListing listing = new CloudFolderListing(new CloudFolder("r", "root"), List.of());
        when(onedrive.listFolders("tok", null)).thenReturn(listing);
        assertSame(listing, service.list(user, CloudProvider.ONEDRIVE, ""));
        assertSame(listing, service.list(user, CloudProvider.ONEDRIVE, null));
    }

    @Test
    void malformedParentIdsNeverReachTheProvider() {
        for (String bad : new String[]{"../x", "a b", "x".repeat(300), "a/b", "id?x=1"}) {
            CloudRequestException e = assertThrows(CloudRequestException.class,
                    () -> service.list(user, CloudProvider.ONEDRIVE, bad));
            assertEquals("CLOUD_FOLDER_INVALID", e.getCode());
        }
        verify(onedrive, never()).listFolders(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void aVanishedFolderIs404WithACode() {
        when(onedrive.listFolders("tok", "gone")).thenThrow(new CloudFolderNotFoundException());
        CloudRequestException e = assertThrows(CloudRequestException.class,
                () -> service.list(user, CloudProvider.ONEDRIVE, "gone"));
        assertEquals(404, e.getStatus());
        assertEquals("CLOUD_FOLDER_MISSING", e.getCode());
    }

    @Test
    void providersWithoutBrowsingOrImplementationAreRejected() {
        CloudRequestException e = assertThrows(CloudRequestException.class,
                () -> service.list(user, CloudProvider.GOOGLE_DRIVE, null));
        assertEquals("CLOUD_PROVIDER_UNSUPPORTED", e.getCode());
        when(onedrive.listFolders("tok", null)).thenThrow(new UnsupportedOperationException());
        assertEquals("CLOUD_PROVIDER_UNSUPPORTED", assertThrows(CloudRequestException.class,
                () -> service.list(user, CloudProvider.ONEDRIVE, null)).getCode());
    }

    @Test
    void createSanitizesTheNameAndTreatsBlankParentAsRoot() {
        when(onedrive.createFolder("tok", null, "My_Papers_")).thenReturn(new CloudFolder("n1", "My_Papers_"));
        CloudFolder created = service.create(user, CloudProvider.ONEDRIVE, "", "My/Papers\n");
        assertEquals("n1", created.id());
    }

    @Test
    void createRejectsBlankNamesAndMalformedParents() {
        assertEquals("CLOUD_FOLDER_NAME_INVALID", assertThrows(CloudRequestException.class,
                () -> service.create(user, CloudProvider.ONEDRIVE, null, "   ")).getCode());
        assertEquals("CLOUD_FOLDER_NAME_INVALID", assertThrows(CloudRequestException.class,
                () -> service.create(user, CloudProvider.ONEDRIVE, null, null)).getCode());
        assertEquals("CLOUD_FOLDER_INVALID", assertThrows(CloudRequestException.class,
                () -> service.create(user, CloudProvider.ONEDRIVE, "../x", "ok")).getCode());
        verify(onedrive, never()).createFolder(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void createInAVanishedParentIs404() {
        when(onedrive.createFolder("tok", "gone", "ok")).thenThrow(new CloudFolderNotFoundException());
        CloudRequestException e = assertThrows(CloudRequestException.class,
                () -> service.create(user, CloudProvider.ONEDRIVE, "gone", "ok"));
        assertEquals(404, e.getStatus());
    }

    @Test
    void longNamesAreCappedAt100() {
        assertEquals(100, CloudFolderService.sanitizeFolderName("x".repeat(300)).length());
    }

    @Test
    void aMissingDriveRootMeansTheAccountNeverActivatedThatDrive() {
        when(onedrive.listFolders("tok", null)).thenThrow(new CloudFolderNotFoundException());
        CloudRequestException e = assertThrows(CloudRequestException.class,
                () -> service.list(user, CloudProvider.ONEDRIVE, null));
        assertEquals(409, e.getStatus());
        assertEquals("CLOUD_DRIVE_UNAVAILABLE", e.getCode());

        when(onedrive.createFolder("tok", null, "ok")).thenThrow(new CloudFolderNotFoundException());
        assertEquals("CLOUD_DRIVE_UNAVAILABLE", assertThrows(CloudRequestException.class,
                () -> service.create(user, CloudProvider.ONEDRIVE, null, "ok")).getCode());
    }
}
