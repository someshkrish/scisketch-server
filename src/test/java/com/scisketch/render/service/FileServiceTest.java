package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.security.S3KeyAccessPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for FileService.requireOwned — the ownership
 * check backing every generic, client-facing download endpoint. This replaced the old
 * key-prefix parsing in S3KeyAccessPolicy now that every object has a real owner.
 */
class FileServiceTest {

    private FileAssetRepository fileAssetRepository;
    private FileService fileService;

    @BeforeEach
    void setUp() {
        fileAssetRepository = mock(FileAssetRepository.class);
        S3Service s3Service = mock(S3Service.class);
        S3KeyAccessPolicy s3KeyAccessPolicy = new S3KeyAccessPolicy();
        OrganizationRepository organizationRepository = mock(OrganizationRepository.class);
        fileService = new FileService(fileAssetRepository, s3Service, s3KeyAccessPolicy, organizationRepository);
    }

    private static FileAsset fileOwnedBy(String userId, boolean isPublic) {
        Users owner = new Users();
        owner.setId(userId);
        FileAsset file = new FileAsset();
        file.setId("file-1");
        file.setUser(owner);
        file.setPublic(isPublic);
        return file;
    }

    @Test
    void allowsOwnerToAccessTheirOwnFile() {
        when(fileAssetRepository.findById("file-1")).thenReturn(Optional.of(fileOwnedBy("user-1", false)));
        FileAsset result = fileService.requireOwned("file-1", "user-1");
        assertEquals("file-1", result.getId());
    }

    @Test
    void deniesCrossTenantAccessToPrivateFile() {
        when(fileAssetRepository.findById("file-1")).thenReturn(Optional.of(fileOwnedBy("user-1", false)));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> fileService.requireOwned("file-1", "user-2"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void allowsAnyAuthenticatedUserToAccessPublicFile() {
        // e.g. a published-template thumbnail — must be viewable by users other than the publisher.
        when(fileAssetRepository.findById("file-1")).thenReturn(Optional.of(fileOwnedBy("user-1", true)));
        FileAsset result = fileService.requireOwned("file-1", "user-2");
        assertEquals("file-1", result.getId());
    }

    @Test
    void throwsNotFoundForUnknownFileId() {
        when(fileAssetRepository.findById("missing")).thenReturn(Optional.empty());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> fileService.requireOwned("missing", "user-1"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    // ---- requireOwnedByKey: same ownership rules, looked up by bucket+key instead of id -----

    @Test
    void requireOwnedByKeyAllowsOwnerToAccessTheirOwnFile() {
        when(fileAssetRepository.findByBucketAndPath("protein-assets", "graphs/x.png"))
                .thenReturn(Optional.of(fileOwnedBy("user-1", false)));
        FileAsset result = fileService.requireOwnedByKey("protein-assets", "graphs/x.png", "user-1");
        assertEquals("file-1", result.getId());
    }

    @Test
    void requireOwnedByKeyDeniesCrossTenantAccess() {
        when(fileAssetRepository.findByBucketAndPath("protein-assets", "graphs/x.png"))
                .thenReturn(Optional.of(fileOwnedBy("user-1", false)));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> fileService.requireOwnedByKey("protein-assets", "graphs/x.png", "user-2"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void requireOwnedByKeyAllowsAnyAuthenticatedUserToAccessPublicFile() {
        when(fileAssetRepository.findByBucketAndPath("protein-assets", "graphs/x.png"))
                .thenReturn(Optional.of(fileOwnedBy("user-1", true)));
        FileAsset result = fileService.requireOwnedByKey("protein-assets", "graphs/x.png", "user-2");
        assertEquals("file-1", result.getId());
    }

    @Test
    void requireOwnedByKeyThrowsNotFoundForUnregisteredKey() {
        when(fileAssetRepository.findByBucketAndPath("protein-assets", "graphs/never-registered.png"))
                .thenReturn(Optional.empty());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> fileService.requireOwnedByKey("protein-assets", "graphs/never-registered.png", "user-1"));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }
}
