package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.OrganizationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Storage is purchased and consumed at the org level -- /usage sums only the
 * files whose `org` (stamped once at upload time, see FileService.registerExisting)
 * is the caller's active workspace, resolved via {@link CurrentOrgResolver}
 * (the JWT's `activeOrgId` claim, kept current by the workspace-switch endpoint
 * reissuing the cookie -- see CurrentOrgContext). Viewing it is restricted to
 * that org's OWNER/ADMIN, same gate as the Organization settings page.
 */
@RestController
@RequestMapping("/storage/v1")
public class StorageController {

    /** Categories the /usage breakdown always shows, in a fixed, stable order. */
    private static final List<FileCategory> DISPLAYED_CATEGORIES = List.of(
            FileCategory.SKETCH, FileCategory.DATASET, FileCategory.GRAPH,
            FileCategory.PROTEIN, FileCategory.UPLOAD);

    private static final List<FileCategory> EXCLUDED_CATEGORIES = List.of(
            FileCategory.EXPORT, FileCategory.PUBLISHED_TEMPLATE,
            // System-generated previews: never the user's or the workspace's storage.
            FileCategory.RENDITION);

    private final FileAssetRepository fileAssetRepository;
    private final OrganizationService organizationService;
    private final CurrentOrgResolver currentOrgResolver;

    public StorageController(FileAssetRepository fileAssetRepository,
            OrganizationService organizationService,
            CurrentOrgResolver currentOrgResolver) {
        this.fileAssetRepository = fileAssetRepository;
        this.organizationService = organizationService;
        this.currentOrgResolver = currentOrgResolver;
    }

    @TokenScope("profile:read")
    @GetMapping("/usage")
    public ResponseEntity<?> getUsage(@AuthenticationPrincipal String userId) {
        try {
            String orgId = currentOrgResolver.resolve(userId);
            if (orgId == null) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No active organization");
            }
            // OWNER/ADMIN only -- a plain MEMBER can't see this org's combined usage,
            // same gate as the Organization settings page.
            organizationService.requireManagerMembership(userId, orgId);

            Map<FileCategory, Double> sizeByCategory = new LinkedHashMap<>();
            for (FileCategory category : DISPLAYED_CATEGORIES) {
                sizeByCategory.put(category, 0.0);
            }
            for (FileAssetRepository.CategoryUsageRow row : fileAssetRepository.sumSizeByCategoryForOrg(orgId, EXCLUDED_CATEGORIES)) {
                if (sizeByCategory.containsKey(row.getCategory())) {
                    sizeByCategory.put(row.getCategory(), row.getTotalMb());
                }
            }

            List<Map<String, Object>> categories = sizeByCategory.entrySet().stream()
                    .map(e -> Map.<String, Object>of("category", e.getKey().name(), "sizeMb", e.getValue()))
                    .toList();

            double totalMb = sizeByCategory.values().stream().mapToDouble(Double::doubleValue).sum();

            return ResponseEntity.ok(Map.of("totalMb", totalMb, "categories", categories));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(Map.of("error", e.getReason() != null ? e.getReason() : "Request failed"));
        }
    }
}
