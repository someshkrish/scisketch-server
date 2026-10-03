package com.scisketch.render.service;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.repository.FileAssetRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StorageQuotaServiceTest {

    private FileAssetRepository files;
    private PlanCatalog plans;
    private StorageQuotaService service;

    private static Entitlement ent(String code) {
        return new Entitlement(code, code, 300, false, Set.of());
    }

    @BeforeEach
    void setUp() {
        files = mock(FileAssetRepository.class);
        plans = mock(PlanCatalog.class);
        service = new StorageQuotaService(files, plans);
        // a 5 GB plan
        when(plans.find("FREE")).thenReturn(Optional.of(new PlanDefinition("FREE", "Free", 150, true, Set.of(), 0, 0, 5, 2)));
    }

    @Test
    void passesWhenTheFileFits() {
        when(files.sumSizeMbForOrg(eq("org1"), any())).thenReturn(1000.0);
        assertDoesNotThrow(() -> service.requireRoom(ent("FREE"), "org1", 10));
    }

    @Test
    void refusesWith413WhenUsedPlusEstimateExceedsTheQuota() {
        when(files.sumSizeMbForOrg(eq("org1"), any())).thenReturn(5 * 1024.0 - 5);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> service.requireRoom(ent("FREE"), "org1", 10));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, ex.getStatusCode());
        assertTrue(ex.getReason().startsWith("STORAGE_QUOTA_EXCEEDED"));
    }

    @Test
    void exactlyFillingTheQuotaIsAllowed() {
        when(files.sumSizeMbForOrg(eq("org1"), any())).thenReturn(5 * 1024.0 - 10);
        assertDoesNotThrow(() -> service.requireRoom(ent("FREE"), "org1", 10));
    }

    @Test
    void staffAreNeverLimitedAndNothingIsQueried() {
        assertDoesNotThrow(() -> service.requireRoom(Entitlement.unlimited(), "org1", 1_000_000));
        verify(files, never()).sumSizeMbForOrg(any(), any());
    }

    @Test
    void noWorkspaceOrUnknownPlanDoesNotBlock() {
        assertDoesNotThrow(() -> service.requireRoom(ent("FREE"), null, 1_000_000));
        when(plans.find("MYSTERY")).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> service.requireRoom(ent("MYSTERY"), "org1", 1_000_000));
    }

    @Test
    void systemRenditionsExportsAndTemplateCopiesNeverCountTowardUsage() {
        assertTrue(StorageQuotaService.EXCLUDED_CATEGORIES.containsAll(
                java.util.List.of(FileCategory.RENDITION, FileCategory.EXPORT, FileCategory.PUBLISHED_TEMPLATE)));
        when(files.sumSizeMbForOrg(eq("org1"), eq(StorageQuotaService.EXCLUDED_CATEGORIES))).thenReturn(0.0);
        service.requireRoom(ent("FREE"), "org1", 1);
        verify(files).sumSizeMbForOrg("org1", StorageQuotaService.EXCLUDED_CATEGORIES);
    }
}
