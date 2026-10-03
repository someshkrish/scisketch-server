package com.scisketch.render.repository;

import com.scisketch.render.modal.SketchFileRef;
import com.scisketch.render.modal.SketchFileRefId;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface SketchFileRefRepository extends JpaRepository<SketchFileRef, SketchFileRefId> {

    @Query("SELECT r.id.fileId FROM SketchFileRef r WHERE r.id.sketchId = :sketchId")
    List<String> findFileIdsBySketchId(@Param("sketchId") String sketchId);

    /** Sketches whose scene graph points at the file; capped by the caller via {@code pageable}. */
    @Query("SELECT r.id.sketchId FROM SketchFileRef r WHERE r.id.fileId = :fileId ORDER BY r.createdAt")
    List<String> findSketchIdsByFileId(@Param("fileId") String fileId, Pageable pageable);

    @Query("SELECT COUNT(r) FROM SketchFileRef r WHERE r.id.fileId = :fileId")
    long countByFileId(@Param("fileId") String fileId);

    @Modifying
    @Query("DELETE FROM SketchFileRef r WHERE r.id.sketchId = :sketchId AND r.id.fileId IN :fileIds")
    int deleteBySketchIdAndFileIds(@Param("sketchId") String sketchId, @Param("fileIds") Collection<String> fileIds);
}
