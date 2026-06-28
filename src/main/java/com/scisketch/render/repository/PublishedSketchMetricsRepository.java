package com.scisketch.render.repository;

import com.scisketch.render.modal.PublishedSketchMetrics;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository
public interface PublishedSketchMetricsRepository extends JpaRepository<PublishedSketchMetrics, String> {
    Optional<PublishedSketchMetrics> findByPublishedSketchId(String publishedSketchId);
}
