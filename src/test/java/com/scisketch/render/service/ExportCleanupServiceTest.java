package com.scisketch.render.service;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.repository.ExportJobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.stubbing.Answer;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regression coverage for a real bug: cleanupExpiredExports used to call
 * fileService.delete(resultFileId) before clearing/saving the job's
 * result_file_id, so the delete always violated the export_jobs -> files FK
 * (the job row still pointed at the file being deleted) and threw, aborting
 * the whole batch and leaving the same stale job to fail again every run.
 */
class ExportCleanupServiceTest {

    private ExportJobRepository exportJobRepository;
    private FileService fileService;
    private ExportCleanupService service;

    @BeforeEach
    void setUp() {
        exportJobRepository = mock(ExportJobRepository.class);
        fileService = mock(FileService.class);
        service = new ExportCleanupService(exportJobRepository, fileService);
    }

    private static ExportJob staleJob(String id, String resultFileId) {
        ExportJob job = new ExportJob();
        job.setId(id);
        job.setStatus("COMPLETED");
        job.setCompletedAt(LocalDateTime.now().minusMinutes(45));
        FileAsset file = new FileAsset();
        file.setId(resultFileId);
        job.setResultFile(file);
        return job;
    }

    @Test
    void clearsTheJobsResultFileBeforeDeletingTheFile() {
        ExportJob job = staleJob("job-1", "file-1");
        when(exportJobRepository.findByStatusAndResultFileIsNotNullAndCompletedAtBefore(eq("COMPLETED"), any()))
                .thenReturn(List.of(job));
        when(exportJobRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.cleanupExpiredExports();

        InOrder order = inOrder(exportJobRepository, fileService);
        order.verify(exportJobRepository).save(job);
        order.verify(fileService).delete("file-1");
    }

    @Test
    void savedJobHasResultFileClearedAndStatusExpired() {
        ExportJob job = staleJob("job-1", "file-1");
        when(exportJobRepository.findByStatusAndResultFileIsNotNullAndCompletedAtBefore(eq("COMPLETED"), any()))
                .thenReturn(List.of(job));
        when(exportJobRepository.save(any())).thenAnswer((Answer<ExportJob>) inv -> {
            ExportJob saved = inv.getArgument(0);
            // At the moment of save, the FK must already be cleared -- this is what
            // actually satisfies the DB constraint before fileService.delete runs.
            assertNull(saved.getResultFile());
            assertEquals("EXPIRED", saved.getStatus());
            return saved;
        });

        service.cleanupExpiredExports();

        verify(exportJobRepository, times(1)).save(job);
    }

    @Test
    void oneJobFailingDoesNotBlockCleaningUpTheRest() {
        ExportJob failing = staleJob("job-1", "file-1");
        ExportJob ok = staleJob("job-2", "file-2");
        when(exportJobRepository.findByStatusAndResultFileIsNotNullAndCompletedAtBefore(eq("COMPLETED"), any()))
                .thenReturn(List.of(failing, ok));
        when(exportJobRepository.save(failing)).thenThrow(new RuntimeException("simulated FK violation"));
        when(exportJobRepository.save(ok)).thenAnswer(inv -> inv.getArgument(0));

        service.cleanupExpiredExports();

        verify(fileService).delete("file-2");
        verify(fileService, times(0)).delete("file-1");
    }
}
