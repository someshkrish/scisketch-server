package com.scisketch.render.controller.v1;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.security.ServiceIdentityTokenService;
import com.scisketch.render.service.FileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for the chart-proxy's ownership-registration
 * behavior: every generated chart image must become an owned FileAsset regardless of whether
 * a sketch thumbnail is also being set, closing the gap where an unregistered key could later
 * be forwarded to /chart/export-job by any user and re-exported (see ExportServiceTest for the
 * validation side of the same fix).
 */
class ChartControllerTest {

    private RestTemplate restTemplate;
    private SketchRepository sketchRepository;
    private UsersRepository usersRepository;
    private FileService fileService;
    private AccessControlService accessControlService;
    private ChartController controller;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        sketchRepository = mock(SketchRepository.class);
        usersRepository = mock(UsersRepository.class);
        fileService = mock(FileService.class);
        accessControlService = mock(AccessControlService.class);
        controller = new ChartController(restTemplate, "http://scisketch-platform:8100", "spring-secret",
                new ServiceIdentityTokenService(), sketchRepository, usersRepository, fileService,
                accessControlService, "protein-assets");
    }

    private static Users userWithId(String id) {
        Users user = new Users();
        user.setId(id);
        return user;
    }

    @SuppressWarnings("unchecked")
    private void stubChartResponse(String imageUrl) {
        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of("image", imageUrl, "format", "png")));
    }

    @Test
    void unauthorizedWhenNoAuthenticatedUser() {
        ResponseEntity<?> resp = controller.proxyChart("bar", null, Map.of("data", Map.of()), null);
        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
    }

    @Test
    void registersChartImageAsOwnedEvenWithoutProjectId() {
        when(usersRepository.findById("user-1")).thenReturn(Optional.of(userWithId("user-1")));
        stubChartResponse("/api/datasets/image?key=graphs/abc123.png");

        controller.proxyChart("bar", null, Map.of("data", Map.of()), "user-1");

        verify(fileService).resolveGraphImageReference(
                eq("/api/datasets/image?key=graphs/abc123.png"), eq("protein-assets"), any(Users.class));
    }

    @Test
    void doesNotAttemptThumbnailCopyWithoutProjectId() {
        when(usersRepository.findById("user-1")).thenReturn(Optional.of(userWithId("user-1")));
        stubChartResponse("/api/datasets/image?key=graphs/abc123.png");

        controller.proxyChart("bar", null, Map.of("data", Map.of()), "user-1");

        verify(sketchRepository, never()).save(any());
    }

    @Test
    void registersChartImageAndCopiesThumbnailWhenProjectIdProvided() {
        Users user = userWithId("user-1");
        when(usersRepository.findById("user-1")).thenReturn(Optional.of(user));
        Sketch sketch = new Sketch();
        sketch.setOwner(user);
        when(sketchRepository.findById("proj-1")).thenReturn(Optional.of(sketch));
        stubChartResponse("/api/datasets/image?key=graphs/abc123.png");

        controller.proxyChart("bar", "proj-1", Map.of("data", Map.of()), "user-1");

        verify(fileService).resolveGraphImageReference(
                eq("/api/datasets/image?key=graphs/abc123.png"), eq("protein-assets"), any(Users.class));
        verify(fileService).copyRaw(eq("protein-assets"), eq("graphs/abc123.png"),
                eq("protein-assets"), eq("sketches/user-1/proj-1/thumbnail.png"), any(Users.class), eq(FileCategory.SKETCH));
        verify(sketchRepository).save(sketch);
    }

    @Test
    void doesNotRegisterAnythingWhenResponseHasNoImageField() {
        when(usersRepository.findById("user-1")).thenReturn(Optional.of(userWithId("user-1")));
        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of("format", "png")));

        controller.proxyChart("bar", null, Map.of("data", Map.of()), "user-1");

        verify(fileService, never()).resolveGraphImageReference(anyString(), anyString(), any(Users.class));
    }

    @Test
    void doesNotRegisterAnythingWhenPythonReturnsNonOk() {
        when(usersRepository.findById("user-1")).thenReturn(Optional.of(userWithId("user-1")));
        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", "bad chart type")));

        controller.proxyChart("bar", null, Map.of("data", Map.of()), "user-1");

        verify(fileService, never()).resolveGraphImageReference(anyString(), anyString(), any(Users.class));
    }
}
