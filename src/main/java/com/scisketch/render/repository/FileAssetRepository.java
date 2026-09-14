package com.scisketch.render.repository;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface FileAssetRepository extends JpaRepository<FileAsset, String> {

    interface CategoryUsageRow {
        FileCategory getCategory();
        Double getTotalMb();
    }

    @Query("SELECT f.category as category, COALESCE(SUM(f.sizeMb), 0) as totalMb FROM FileAsset f " +
           "WHERE f.user.id = :userId AND f.category NOT IN (:excludedCategories) GROUP BY f.category")
    List<CategoryUsageRow> sumSizeByCategory(@Param("userId") String userId,
            @Param("excludedCategories") List<FileCategory> excludedCategories);

    /** Total storage across a set of users (an org's active members), excluding
     * the same categories the per-user usage breakdown excludes -- backs
     * OrganizationController's Plan.storageUsedGb. */
    @Query("SELECT COALESCE(SUM(f.sizeMb), 0) FROM FileAsset f " +
           "WHERE f.user.id IN (:userIds) AND f.category NOT IN (:excludedCategories)")
    double sumSizeMbForUsers(@Param("userIds") List<String> userIds,
            @Param("excludedCategories") List<FileCategory> excludedCategories);

    List<FileAsset> findByCategoryOrderByCreatedAtDesc(FileCategory category);

    List<FileAsset> findByUser_IdAndCategoryOrderByCreatedAtDesc(String userId, FileCategory category);

    /** Looks up a FileAsset by its actual storage location rather than its id -- backs
     * FileService.requireOwnedByKey, for callers that only have a raw bucket+key pair. */
    Optional<FileAsset> findByBucketAndPath(String bucket, String path);
}
