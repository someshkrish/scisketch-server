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

    /** Total storage actually CREATED IN this workspace (files.org_id, stamped once at
     * upload time -- see FileService.registerExisting), excluding the same categories
     * the per-user usage breakdown excludes. Backs OrganizationController's
     * Plan.storageUsedGb. Deliberately NOT a rollup over every active member's total
     * personal storage (the old approach) -- that double-counted anyone in more than
     * one org, since their whole history counted against every org they belonged to
     * at once, and undercounted nothing a member created while acting as a DIFFERENT
     * workspace. */
    @Query("SELECT COALESCE(SUM(f.sizeMb), 0) FROM FileAsset f " +
           "WHERE f.org.id = :orgId AND f.category NOT IN (:excludedCategories)")
    double sumSizeMbForOrg(@Param("orgId") String orgId,
            @Param("excludedCategories") List<FileCategory> excludedCategories);

    /** Same rollup as {@link #sumSizeMbForOrg}, broken down per category -- backs
     * StorageController's /usage breakdown. */
    @Query("SELECT f.category as category, COALESCE(SUM(f.sizeMb), 0) as totalMb FROM FileAsset f " +
           "WHERE f.org.id = :orgId AND f.category NOT IN (:excludedCategories) GROUP BY f.category")
    List<CategoryUsageRow> sumSizeByCategoryForOrg(@Param("orgId") String orgId,
            @Param("excludedCategories") List<FileCategory> excludedCategories);

    List<FileAsset> findByCategoryOrderByCreatedAtDesc(FileCategory category);

    List<FileAsset> findByUser_IdAndCategoryOrderByCreatedAtDesc(String userId, FileCategory category);

    /** Paginated listing of a user's files in one category, newest first; {@code search} (pre-lowercased
     * and wrapped in %, or null) matches the stored key, which ends with the original file name. */
    @Query("SELECT f FROM FileAsset f WHERE f.user.id = :userId AND f.category = :category " +
           "AND (:search IS NULL OR LOWER(f.path) LIKE :search) ORDER BY f.createdAt DESC")
    org.springframework.data.domain.Page<FileAsset> pageByUserAndCategory(
            @Param("userId") String userId,
            @Param("category") FileCategory category,
            @Param("search") String search,
            org.springframework.data.domain.Pageable pageable);

    /** Looks up a FileAsset by its actual storage location rather than its id -- backs
     * FileService.requireOwnedByKey, for callers that only have a raw bucket+key pair. */
    Optional<FileAsset> findByBucketAndPath(String bucket, String path);
}
