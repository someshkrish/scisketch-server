package com.scisketch.render.repository;

import com.scisketch.render.modal.Graph;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@Repository
public interface GraphRepository extends JpaRepository<Graph, String> {
    Page<Graph> findByDatasetProjectId(String projectId, Pageable pageable);
    long countByDatasetProjectId(String projectId);
    List<Graph> findByDatasetId(String datasetId);

    @Query("SELECT g FROM Graph g LEFT JOIN g.dataset d LEFT JOIN g.config c " +
           "WHERE d.projectId = :projectId " +
           "AND (:datasetId IS NULL OR d.id = :datasetId) " +
           "AND (:search IS NULL OR LOWER(g.name) LIKE :search " +
           "OR LOWER(g.type) LIKE :search " +
           "OR LOWER(d.name) LIKE :search " +
           "OR LOWER(c.xAxis) LIKE :search " +
           "OR LOWER(c.yAxes) LIKE :search)")
    Page<Graph> searchGraphs(@Param("projectId") String projectId,
                             @Param("datasetId") String datasetId,
                             @Param("search") String search,
                             Pageable pageable);
}
