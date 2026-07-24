package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.UsersRepository;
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

@RestController
@RequestMapping("/storage/v1")
public class StorageController {

    /** Categories the /usage breakdown always shows, in a fixed, stable order. */
    private static final List<FileCategory> DISPLAYED_CATEGORIES = List.of(
            FileCategory.SKETCH, FileCategory.DATASET, FileCategory.GRAPH,
            FileCategory.PROTEIN, FileCategory.UPLOAD);

    private static final List<FileCategory> EXCLUDED_CATEGORIES = List.of(
            FileCategory.EXPORT, FileCategory.PUBLISHED_TEMPLATE);

    private final FileAssetRepository fileAssetRepository;
    private final UsersRepository usersRepository;

    public StorageController(FileAssetRepository fileAssetRepository, UsersRepository usersRepository) {
        this.fileAssetRepository = fileAssetRepository;
        this.usersRepository = usersRepository;
    }

    @GetMapping("/usage")
    public ResponseEntity<?> getUsage(@AuthenticationPrincipal String userId) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

        Map<FileCategory, Double> sizeByCategory = new LinkedHashMap<>();
        for (FileCategory category : DISPLAYED_CATEGORIES) {
            sizeByCategory.put(category, 0.0);
        }
        for (FileAssetRepository.CategoryUsageRow row : fileAssetRepository.sumSizeByCategory(user.getId(), EXCLUDED_CATEGORIES)) {
            if (sizeByCategory.containsKey(row.getCategory())) {
                sizeByCategory.put(row.getCategory(), row.getTotalMb());
            }
        }

        List<Map<String, Object>> categories = sizeByCategory.entrySet().stream()
                .map(e -> Map.<String, Object>of("category", e.getKey().name(), "sizeMb", e.getValue()))
                .toList();

        double totalMb = sizeByCategory.values().stream().mapToDouble(Double::doubleValue).sum();

        return ResponseEntity.ok(Map.of("totalMb", totalMb, "categories", categories));
    }
}
