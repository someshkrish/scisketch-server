package com.scisketch.render.service;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.security.ServiceIdentityTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for ExportService.createExportJob's "Dataset or
 * Graph export via Python service" branch (csv/png/jpeg formats) -- specifically the fix that
 * rebuilds `options` from validated fields instead of forwarding the client's raw map, and
 * validates a png/jpeg export's `key` against an owned FileAsset before forwarding it to
 * /chart/export-job. See ChartControllerTest for where that FileAsset actually gets registered
 * (chart generation time) -- this test covers the consumption/validation side of the same fix.
 */
class ExportServiceTest {

    private ExportJobRepository exportJobRepository;
    private FileService fileService;
    private RestTemplate restTemplate;
    private ExportService exportService;

    @BeforeEach
    void setUp() {
        exportJobRepository = mock(ExportJobRepository.class);
        fileService = mock(FileService.class);
        FileAssetRepository fileAssetRepository = mock(FileAssetRepository.class);
        EntitlementService entitlementService = mock(EntitlementService.class);
        restTemplate = mock(RestTemplate.class);
        exportService = new ExportService(exportJobRepository, fileService, SketchContentTestSupport.plain(), mock(SceneGraphImageInliner.class), fileAssetRepository,
                entitlementService, restTemplate, new ServiceIdentityTokenService(), mock(CurrentOrgResolver.class));
        ReflectionTestUtils.setField(exportService, "springServiceSecret", "spring-secret");
        ReflectionTestUtils.setField(exportService, "downloadBucket", "sketch-download");
        ReflectionTestUtils.setField(exportService, "assetsBucket", "protein-assets");
        ReflectionTestUtils.setField(exportService, "serverUrl", "http://scisketch-server:8080");
        ReflectionTestUtils.setField(exportService, "pythonUtilsUrl", "http://scisketch-platform:8100");

        when(exportJobRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static Users userWithId(String id) {
        Users user = new Users();
        user.setId(id);
        return user;
    }

    @SuppressWarnings("unchecked")
    private void stubPythonAccepts() {
        when(restTemplate.postForEntity(anyString(), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.accepted().body(Map.of("status", "ACCEPTED")));
    }

    @SuppressWarnings("unchecked")
    @Test
    void pngExportWithOwnedKeyForwardsOnlyValidatedFields() {
        Users user = userWithId("user-1");
        when(fileService.requireOwnedByKey("protein-assets", "graphs/abc.png", "user-1"))
                .thenReturn(new FileAsset());
        stubPythonAccepts();

        Map<String, Object> exportOptions = Map.of(
                "key", "/api/datasets/image?key=graphs/abc.png",
                "dpi", 300,
                "filename", "my-chart",
                "maliciousExtraField", "should-not-be-forwarded");

        exportService.createExportJob(null, user, "png", null, exportOptions);

        verify(fileService).requireOwnedByKey("protein-assets", "graphs/abc.png", "user-1");

        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(eq("http://scisketch-platform:8100/chart/export-job"), captor.capture(), eq(Map.class));
        Map<String, Object> forwardedOptions = (Map<String, Object>) captor.getValue().getBody().get("options");

        assertEquals("/api/datasets/image?key=graphs/abc.png", forwardedOptions.get("key"));
        assertEquals(300, forwardedOptions.get("dpi"));
        assertEquals("my-chart", forwardedOptions.get("filename"));
        assertFalse(forwardedOptions.containsKey("maliciousExtraField"));
    }

    @Test
    void pngExportWithKeyOwnedBySomeoneElseFailsTheJobInsteadOfForwarding() {
        Users user = userWithId("user-1");
        when(fileService.requireOwnedByKey("protein-assets", "graphs/someone-elses.png", "user-1"))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));

        ExportJob job = exportService.createExportJob(null, user, "png", null,
                Map.of("key", "graphs/someone-elses.png"));

        assertEquals("FAILED", job.getStatus());
        verify(restTemplate, never()).postForEntity(anyString(), any(HttpEntity.class), eq(Map.class));
    }

    @Test
    void pngExportWithUnregisteredKeyFailsTheJob() {
        Users user = userWithId("user-1");
        when(fileService.requireOwnedByKey("protein-assets", "graphs/never-existed.png", "user-1"))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found"));

        ExportJob job = exportService.createExportJob(null, user, "png", null,
                Map.of("key", "graphs/never-existed.png"));

        assertEquals("FAILED", job.getStatus());
        verify(restTemplate, never()).postForEntity(anyString(), any(HttpEntity.class), eq(Map.class));
    }

    @SuppressWarnings("unchecked")
    @Test
    void csvExportForwardsOnlyKnownFieldsWithNoKeyValidation() {
        Users user = userWithId("user-1");
        stubPythonAccepts();

        Map<String, Object> exportOptions = Map.of(
                "name", "my-dataset",
                "columns", List.of("a", "b"),
                "data", List.of(Map.of("a", 1, "b", 2)));

        exportService.createExportJob(null, user, "csv", null, exportOptions);

        verify(fileService, never()).requireOwnedByKey(anyString(), anyString(), anyString());

        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).postForEntity(anyString(), captor.capture(), eq(Map.class));
        Map<String, Object> forwardedOptions = (Map<String, Object>) captor.getValue().getBody().get("options");
        assertEquals("my-dataset", forwardedOptions.get("name"));
    }

    @Test
    void pngExportWithNoKeyAtAllStillSucceeds() {
        Users user = userWithId("user-1");
        stubPythonAccepts();

        ExportJob job = exportService.createExportJob(null, user, "png", null, Map.of("filename", "no-key"));

        assertEquals("PENDING", job.getStatus());
        verify(fileService, never()).requireOwnedByKey(anyString(), anyString(), anyString());
    }
}
