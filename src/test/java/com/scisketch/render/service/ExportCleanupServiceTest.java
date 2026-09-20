package com.scisketch.render.service;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.repository.ExportJobRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExportCleanupServiceTest {
    @Test
    void aDeliveryStuckForTooLongIsFailedInsteadOfLookingInProgressForever() {
        ExportJobRepository repo = mock(ExportJobRepository.class);
        ExportJob stuck = new ExportJob();
        stuck.setId("j1");
        stuck.setStatus("DELIVERING");
        when(repo.findByStatusAndResultFileIsNotNullAndCompletedAtBefore(eq("COMPLETED"), any())).thenReturn(List.of());
        when(repo.findByStatusAndUpdatedAtBefore(eq("DELIVERING"), any(LocalDateTime.class))).thenReturn(List.of(stuck));
        ExportCleanupService service = new ExportCleanupService(repo, mock(FileService.class));

        service.cleanupExpiredExports();

        assertEquals("FAILED", stuck.getStatus());
        assertEquals("CLOUD_DELIVERY_TIMEOUT", stuck.getCloudErrorCode());
        assertNotNull(stuck.getCompletedAt());
        verify(repo).save(stuck);
    }
}
