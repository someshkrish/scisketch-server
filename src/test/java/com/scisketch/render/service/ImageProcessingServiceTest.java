package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.ProcessingStatus;
import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ProteinRecentRepository;
import com.scisketch.render.security.ServiceIdentityTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for ImageProcessingService, specifically the
 * behavior that changed when its thumb_md_key/thumb_sm_key extraction moved onto the shared
 * RemoteFileResult extractor: a "success" response missing either key is now treated as a
 * failed operation end-to-end (ProteinRecent -> FAILED), rather than the old behavior of
 * silently registering whichever key WAS present and leaving the other one simply unset.
 */
class ImageProcessingServiceTest {

    private RestTemplate restTemplate;
    private ProteinRecentRepository repository;
    private FileService fileService;
    private ImageProcessingService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        repository = mock(ProteinRecentRepository.class);
        fileService = mock(FileService.class);
        service = new ImageProcessingService(restTemplate, repository, fileService, new ServiceIdentityTokenService());
        ReflectionTestUtils.setField(service, "utilsUrl", "http://scisketch-platform:8100");
        ReflectionTestUtils.setField(service, "springServiceSecret", "test-spring-service-secret");
        ReflectionTestUtils.setField(service, "bucket", "protein-assets");
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static ProteinRecent recentWithId(String id) {
        ProteinRecent p = new ProteinRecent();
        p.setId(id);
        p.setUser(new Users());
        return p;
    }

    @SuppressWarnings("unchecked")
    private void stubUtilsResponse(Map<String, Object> response) {
        when(restTemplate.postForObject(anyString(), any(HttpEntity.class), eq(Map.class))).thenReturn(response);
    }

    @Test
    void successResponseWithBothThumbnailsRegistersBothAndMarksCompleted() {
        when(repository.findById("p1")).thenReturn(Optional.of(recentWithId("p1")));
        stubUtilsResponse(Map.of(
                "status", "success",
                "thumb_md_key", "thumbnails/x.png", "thumb_md_size", 512,
                "thumb_sm_key", "icons/x.png", "thumb_sm_size", 128));
        FileAsset thumb = new FileAsset();
        FileAsset icon = new FileAsset();
        when(fileService.registerExisting(eq("protein-assets"), eq("thumbnails/x.png"), eq(512L), eq("image/png"),
                any(), eq(FileCategory.PROTEIN))).thenReturn(thumb);
        when(fileService.registerExisting(eq("protein-assets"), eq("icons/x.png"), eq(128L), eq("image/png"),
                any(), eq(FileCategory.PROTEIN))).thenReturn(icon);

        ProteinRecent result = service.processSynchronously("p1", "original/x.png", "1ABC");

        assertEquals(ProcessingStatus.COMPLETED, result.getStatus());
        assertEquals(thumb, result.getThumbnailFile());
        assertEquals(icon, result.getIconFile());
    }

    @Test
    void successResponseMissingOneThumbnailKeyIsTreatedAsFailedNotPartiallyRegistered() {
        when(repository.findById("p1")).thenReturn(Optional.of(recentWithId("p1")));
        // thumb_sm_key is entirely absent -- previously this silently registered only the
        // thumbnail and left the icon unset; now the whole operation is rejected.
        stubUtilsResponse(Map.of(
                "status", "success",
                "thumb_md_key", "thumbnails/x.png", "thumb_md_size", 512));

        ProteinRecent result = service.processSynchronously("p1", "original/x.png", "1ABC");

        assertEquals(ProcessingStatus.FAILED, result.getStatus());
        verify(fileService, never()).registerExisting(anyString(), anyString(), anyLong(), anyString(), any(), any());
    }

    @Test
    void successResponseWithZeroSizeThumbnailIsTreatedAsFailed() {
        when(repository.findById("p1")).thenReturn(Optional.of(recentWithId("p1")));
        stubUtilsResponse(Map.of(
                "status", "success",
                "thumb_md_key", "thumbnails/x.png", "thumb_md_size", 0,
                "thumb_sm_key", "icons/x.png", "thumb_sm_size", 128));

        ProteinRecent result = service.processSynchronously("p1", "original/x.png", "1ABC");

        assertEquals(ProcessingStatus.FAILED, result.getStatus());
    }

    @Test
    void nonSuccessStatusIsMarkedFailedWithoutTouchingFiles() {
        when(repository.findById("p1")).thenReturn(Optional.of(recentWithId("p1")));
        stubUtilsResponse(Map.of("status", "error", "message", "boom"));

        ProteinRecent result = service.processSynchronously("p1", "original/x.png", "1ABC");

        assertEquals(ProcessingStatus.FAILED, result.getStatus());
        verify(fileService, never()).registerExisting(anyString(), anyString(), anyLong(), anyString(), any(), any());
    }

    @Test
    void caseSensitiveSuccessCheckRejectsDifferentCasing() {
        // Confirmed intentionally NOT unified with JobStatus's case-insensitive parsing --
        // this is a synchronous success/failure signal, not the async RUNNING/COMPLETED/
        // FAILED vocabulary the callback endpoints use, and changing its casing behavior
        // would be an unrelated, unrequested behavior change to /process's contract.
        when(repository.findById("p1")).thenReturn(Optional.of(recentWithId("p1")));
        stubUtilsResponse(Map.of("status", "Success", "thumb_md_key", "a", "thumb_md_size", 1,
                "thumb_sm_key", "b", "thumb_sm_size", 1));

        ProteinRecent result = service.processSynchronously("p1", "original/x.png", "1ABC");

        assertEquals(ProcessingStatus.FAILED, result.getStatus());
    }

    @Test
    void restTemplateExceptionIsMarkedFailed() {
        when(repository.findById("p1")).thenReturn(Optional.of(recentWithId("p1")));
        when(restTemplate.postForObject(anyString(), any(HttpEntity.class), eq(Map.class)))
                .thenThrow(new RuntimeException("connection refused"));

        ProteinRecent result = service.processSynchronously("p1", "original/x.png", "1ABC");

        assertEquals(ProcessingStatus.FAILED, result.getStatus());
    }
}
