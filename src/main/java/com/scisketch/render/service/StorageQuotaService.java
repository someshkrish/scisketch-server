package com.scisketch.render.service;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Pre-flight check that a new user-owned file fits in the active workspace's storage plan.
 *
 * <p>The plan quota ({@code plans.json} {@code storageQuotaGb}) is shown on the License page but,
 * as of this class, was not enforced anywhere: ordinary uploads are not checked. This service
 * exists for the import flow, which creates files of a size the user chooses (a 600 dpi slide is
 * tens of MB), and can be reused by other paths later. It does not change upload behaviour.</p>
 *
 * <p>Usage is the same figure the License page shows: files created in the workspace
 * ({@code files.org_id}), excluding the categories that never count (exports, published-template
 * copies, system renditions). Org staff ({@link Entitlement#unlimited()}) are never limited.</p>
 */
@Service
public class StorageQuotaService {

    static final List<FileCategory> EXCLUDED_CATEGORIES =
            List.of(FileCategory.EXPORT, FileCategory.PUBLISHED_TEMPLATE, FileCategory.RENDITION);
    private static final double MB_PER_GB = 1024.0;

    private final FileAssetRepository fileAssetRepository;
    private final PlanCatalog planCatalog;

    public StorageQuotaService(FileAssetRepository fileAssetRepository, PlanCatalog planCatalog) {
        this.fileAssetRepository = fileAssetRepository;
        this.planCatalog = planCatalog;
    }

    /**
     * @param orgId       the caller's active workspace (null means no workspace, nothing to check against)
     * @param estimatedMb size the new file is expected to have; the check is {@code used + estimate <= quota}
     * @throws ResponseStatusException 413 when it would not fit
     */
    public void requireRoom(Entitlement entitlement, String orgId, double estimatedMb) {
        if (orgId == null || "ADMIN".equals(entitlement.planCode())) {
            return;
        }
        PlanDefinition plan = planCatalog.find(entitlement.planCode()).orElse(null);
        if (plan == null) {
            return; // unknown plan is a misconfiguration handled (and logged) by EntitlementService; do not block on it
        }
        double usedMb = fileAssetRepository.sumSizeMbForOrg(orgId, EXCLUDED_CATEGORIES);
        double quotaMb = plan.storageQuotaGb() * MB_PER_GB;
        if (usedMb + estimatedMb > quotaMb) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "STORAGE_QUOTA_EXCEEDED: this workspace's storage is full for the " + plan.name() + " plan.");
        }
    }
}
