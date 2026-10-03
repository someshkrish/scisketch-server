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

    /** Sketch ("project") ids of graphs whose rendered image is the given file -- FileAccessService:
     * a graph image is readable by anyone who can VIEW the sketch the graph belongs to. */
    @Query("SELECT d.projectId FROM Graph g JOIN g.dataset d WHERE g.imageFile.id = :fileId AND d.projectId IS NOT NULL")
    List<String> findProjectIdsByImageFileId(@Param("fileId") String fileId, Pageable pageable);

    /** Picker "Mine": graphs (with a rendered image) in sketches the caller owns in their active workspace.
     * search is passed pre-lowercased and pre-wrapped in % (same convention as searchGraphs). */
    @Query("SELECT g FROM Graph g JOIN g.dataset d " +
           "WHERE g.imageFile IS NOT NULL " +
           "AND d.projectId IN (SELECT s.id FROM Sketch s WHERE s.owner.id = :userId AND s.org.id = :orgId) " +
           "AND (:datasetId IS NULL OR d.id = :datasetId) " +
           "AND (:search IS NULL OR LOWER(g.name) LIKE :search OR LOWER(d.name) LIKE :search OR LOWER(g.type) LIKE :search)")
    Page<Graph> findPickableMine(@Param("userId") String userId,
                                 @Param("orgId") String orgId,
                                 @Param("datasetId") String datasetId,
                                 @Param("search") String search,
                                 Pageable pageable);

    /** Picker "Shared": graphs (with a rendered image) in sketches someone else owns that are shared with the
     * caller, directly, via their active org, or through a shared folder (folderIds already includes descendants,
     * see AccessControlService.sharedScope). */
    @Query("SELECT g FROM Graph g JOIN g.dataset d " +
           "WHERE g.imageFile IS NOT NULL " +
           "AND d.projectId IN (SELECT s.id FROM Sketch s WHERE s.owner.id <> :userId " +
           "     AND (s.folder.id IN :folderIds OR s.id IN :sketchIds)) " +
           "AND (:datasetId IS NULL OR d.id = :datasetId) " +
           "AND (:search IS NULL OR LOWER(g.name) LIKE :search OR LOWER(d.name) LIKE :search OR LOWER(g.type) LIKE :search)")
    Page<Graph> findPickableShared(@Param("userId") String userId,
                                   @Param("folderIds") java.util.Collection<String> folderIds,
                                   @Param("sketchIds") java.util.Collection<String> sketchIds,
                                   @Param("datasetId") String datasetId,
                                   @Param("search") String search,
                                   Pageable pageable);
}
