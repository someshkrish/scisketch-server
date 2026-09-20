package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CloudDestinationService;
import com.scisketch.render.service.CloudDestinationService.CloudDestination;
import com.scisketch.render.service.CloudRequestException;
import com.scisketch.render.service.ExportService;
import com.scisketch.render.service.FileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExportControllerCloudTest {
    private ExportService exportService;
    private ExportJobRepository exportJobRepository;
    private SketchRepository sketchRepository;
    private UsersRepository usersRepository;
    private FileService fileService;
    private CloudDestinationService destinations;
    private ExportController controller;
    private Users user;
    private Sketch sketch;

    @BeforeEach
    void setUp() {
        exportService = mock(ExportService.class);
        exportJobRepository = mock(ExportJobRepository.class);
        sketchRepository = mock(SketchRepository.class);
        usersRepository = mock(UsersRepository.class);
        fileService = mock(FileService.class);
        destinations = mock(CloudDestinationService.class);
        controller = new ExportController(exportService, exportJobRepository, sketchRepository,
                usersRepository, fileService, destinations);

        user = new Users();
        user.setId("u1");
        sketch = new Sketch();
        sketch.setId("s1");
        sketch.setOwner(user);
        when(usersRepository.findById("u1")).thenReturn(Optional.of(user));
        when(sketchRepository.findById("s1")).thenReturn(Optional.of(sketch));
    }

    @Test
    void aCloudRequestPassesTheResolvedDestinationToTheService() {
        CloudDestination dest = new CloudDestination(CloudProvider.GOOGLE_DRIVE, "folder-1", "Papers");
        when(destinations.resolve(eq(sketch), eq(user), eq("pptx"), eq("GOOGLE_DRIVE"), any()))
                .thenReturn(Optional.of(dest));
        ExportJob job = new ExportJob();
        job.setId("j1");
        job.setStatus("PENDING");
        when(exportService.createExportJob(eq(sketch), eq(user), eq("pptx"), any(), any(), eq(dest))).thenReturn(job);

        ResponseEntity<?> resp = controller.createExportJob("u1", "s1", Map.of(
                "format", "pptx", "slideIds", List.of("a"), "destination", "GOOGLE_DRIVE",
                "cloudFolder", Map.of("id", "folder-1", "name", "Papers")));

        assertEquals(HttpStatus.ACCEPTED, resp.getStatusCode());
    }

    @Test
    void aDownloadRequestStillGoesThroughWithNoDestination() {
        when(destinations.resolve(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        ExportJob job = new ExportJob();
        job.setId("j1");
        job.setStatus("PENDING");
        when(exportService.createExportJob(any(), any(), any(), any(), any(), eq(null))).thenReturn(job);

        ResponseEntity<?> resp = controller.createExportJob("u1", "s1",
                Map.of("format", "pdf", "slideIds", List.of("a")));

        assertEquals(HttpStatus.ACCEPTED, resp.getStatusCode());
    }

    @Test
    void cloudValidationFailuresBecomeAStatusWithAMachineReadableCodeAndNoJob() {
        when(destinations.resolve(any(), any(), any(), any(), any()))
                .thenThrow(new CloudRequestException(409, "CLOUD_FOLDER_REQUIRED", "Choose a destination folder"));

        ResponseEntity<?> resp = controller.createExportJob("u1", "s1", Map.of(
                "format", "pptx", "slideIds", List.of("a"), "destination", "GOOGLE_DRIVE"));

        assertEquals(HttpStatus.CONFLICT, resp.getStatusCode());
        assertEquals("CLOUD_FOLDER_REQUIRED", ((Map<?, ?>) resp.getBody()).get("code"));
        verify(exportService, never()).createExportJob(any(), any(), any(), any(), any(), any());
    }

    @Test
    void anotherUsersSketchIsStillNotFound() {
        Users other = new Users();
        other.setId("u2");
        sketch.setOwner(other);
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> controller.createExportJob("u1", "s1", Map.of("format", "pptx", "slideIds", List.of("a"))));
        verify(destinations, never()).resolve(any(), any(), any(), any(), any());
    }

    @Test
    void pollExposesTheCloudResultAndNeverAPresignedDownloadForCloudJobs() {
        ExportJob job = new ExportJob();
        job.setId("j1");
        job.setFormat("pptx");
        job.setStatus("COMPLETED");
        job.setDestination("GOOGLE_DRIVE");
        job.setExternalFileUrl("https://docs.google.com/presentation/d/x/edit");
        FileAsset file = new FileAsset();
        file.setId("f1");
        job.setResultFile(file);
        when(exportJobRepository.findByIdAndUser("j1", user)).thenReturn(Optional.of(job));

        Map<?, ?> body = (Map<?, ?>) controller.getExportJobStatus("u1", "j1").getBody();

        assertEquals("GOOGLE_DRIVE", body.get("destination"));
        assertEquals("https://docs.google.com/presentation/d/x/edit", body.get("externalFileUrl"));
        assertEquals("", body.get("downloadUrl"));
        assertEquals("", body.get("cloudErrorCode"));
        verify(fileService, never()).presignedDownloadUrl(any(), any(), any());
    }

    @Test
    void pollOfADownloadJobStillMintsThePresignedUrl() {
        ExportJob job = new ExportJob();
        job.setId("j2");
        job.setFormat("pdf");
        job.setStatus("COMPLETED");
        job.setResultFilename("x.pdf");
        job.setContentType("application/pdf");
        FileAsset file = new FileAsset();
        file.setId("f2");
        job.setResultFile(file);
        when(exportJobRepository.findByIdAndUser("j2", user)).thenReturn(Optional.of(job));
        when(fileService.presignedDownloadUrl("f2", "x.pdf", "application/pdf")).thenReturn("https://s3/x");

        Map<?, ?> body = (Map<?, ?>) controller.getExportJobStatus("u1", "j2").getBody();

        assertEquals("https://s3/x", body.get("downloadUrl"));
        assertEquals("DOWNLOAD", body.get("destination"));
    }

    @Test
    void aFailedCloudJobSurfacesItsErrorCode() {
        ExportJob job = new ExportJob();
        job.setId("j3");
        job.setFormat("pptx");
        job.setStatus("FAILED");
        job.setDestination("GOOGLE_DRIVE");
        job.setCloudErrorCode("CLOUD_FOLDER_MISSING");
        job.setErrorMessage("The destination folder no longer exists.");
        when(exportJobRepository.findByIdAndUser("j3", user)).thenReturn(Optional.of(job));

        Map<?, ?> body = (Map<?, ?>) controller.getExportJobStatus("u1", "j3").getBody();

        assertEquals("CLOUD_FOLDER_MISSING", body.get("cloudErrorCode"));
    }
}
