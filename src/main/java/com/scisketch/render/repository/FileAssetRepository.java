package com.scisketch.render.repository;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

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

    List<FileAsset> findByCategoryOrderByCreatedAtDesc(FileCategory category);

    List<FileAsset> findByUser_IdAndCategoryOrderByCreatedAtDesc(String userId, FileCategory category);
}
