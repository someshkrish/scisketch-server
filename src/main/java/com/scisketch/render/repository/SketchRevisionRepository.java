package com.scisketch.render.repository;

import com.scisketch.render.modal.SketchRevision;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SketchRevisionRepository extends JpaRepository<SketchRevision, String> {

    /** The caller's own revisions of a sketch, newest first. Nobody else's are ever visible. */
    @Query("SELECT r FROM SketchRevision r JOIN FETCH r.file WHERE r.sketch.id = :sketchId AND r.user.id = :userId ORDER BY r.createdAt DESC")
    List<SketchRevision> findOwn(@Param("sketchId") String sketchId, @Param("userId") String userId);

    @Query("SELECT r FROM SketchRevision r JOIN FETCH r.file WHERE r.id = :id AND r.sketch.id = :sketchId AND r.user.id = :userId")
    Optional<SketchRevision> findOwnById(@Param("id") String id, @Param("sketchId") String sketchId, @Param("userId") String userId);

    long countBySketch_IdAndUser_Id(String sketchId, String userId);

    Optional<SketchRevision> findFirstBySketch_IdAndUser_IdOrderByCreatedAtDesc(String sketchId, String userId);

    /** The caller's newest revision holding exactly this content ({@code RevisionService.contentHash}). */
    Optional<SketchRevision> findFirstBySketch_IdAndUser_IdAndContentHashOrderByCreatedAtDesc(String sketchId, String userId, String contentHash);

    /** The sketch's final revision (what viewers and publishing use), if the owner has chosen one. */
    @Query("SELECT r FROM SketchRevision r JOIN FETCH r.file WHERE r.sketch.id = :sketchId AND r.isFinal = true")
    Optional<SketchRevision> findFinal(@Param("sketchId") String sketchId);

    /** Clears the final flag on the sketch's revisions (at most one has it). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SketchRevision r SET r.isFinal = false WHERE r.sketch.id = :sketchId AND r.isFinal = true")
    int clearFinal(@Param("sketchId") String sketchId);

    /** Points every revision whose parent is {@code oldParentId} at {@code newParentId} (null: no parent). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SketchRevision r SET r.parentId = :newParentId WHERE r.parentId = :oldParentId")
    int reparent(@Param("oldParentId") String oldParentId, @Param("newParentId") String newParentId);

    /** Snapshot file ids of every revision of a sketch (any user), captured before the sketch is deleted. */
    @Query("SELECT r.file.id FROM SketchRevision r WHERE r.sketch.id = :sketchId")
    List<String> findFileIdsBySketchId(@Param("sketchId") String sketchId);
}
