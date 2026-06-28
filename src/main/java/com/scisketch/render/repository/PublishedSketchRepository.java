package com.scisketch.render.repository;

import com.scisketch.render.modal.PublishedSketch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

@Repository
public interface PublishedSketchRepository extends JpaRepository<PublishedSketch, String> {
    List<PublishedSketch> findBySketchId(String sketchId);

    @Query("SELECT ps FROM PublishedSketch ps WHERE " +
           "(:type IS NULL OR ps.type = :type) AND " +
           "(:category IS NULL OR ps.category = :category) AND " +
           "(:search IS NULL OR LOWER(ps.name) LIKE :search)")
    Page<PublishedSketch> searchTemplates(
            @Param("type") Integer type,
            @Param("category") String category,
            @Param("search") String search,
            Pageable pageable);
}
