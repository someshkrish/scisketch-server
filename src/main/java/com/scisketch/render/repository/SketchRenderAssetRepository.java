package com.scisketch.render.repository;

import com.scisketch.render.modal.RenderAssetKind;
import com.scisketch.render.modal.SketchRenderAsset;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SketchRenderAssetRepository extends JpaRepository<SketchRenderAsset, String> {

    /** Preview file ids of a sketch, captured before the sketch is deleted so they can be removed afterwards. */
    @Query("SELECT a.lowFile.id FROM SketchRenderAsset a WHERE a.sketch.id = :sketchId AND a.lowFile IS NOT NULL")
    List<String> findLowFileIdsBySketchId(@Param("sketchId") String sketchId);

    /** Sketches that own the given preview file -- backs FileAccessService's rule for RENDITION files. */
    @Query("SELECT a.sketch.id FROM SketchRenderAsset a WHERE a.lowFile.id = :fileId")
    List<String> findSketchIdsByLowFileId(@Param("fileId") String fileId, Pageable pageable);

    List<SketchRenderAsset> findBySketch_IdAndKind(String sketchId, RenderAssetKind kind);

    Page<SketchRenderAsset> findBySketch_IdAndKindOrderByPositionAsc(String sketchId, RenderAssetKind kind, Pageable pageable);

    long countBySketch_IdAndKind(String sketchId, RenderAssetKind kind);

    /** [sketchId, previewFileId] of the FIRST slide's preview for each given sketch that has one -- the picker's card image. */
    @Query("SELECT a.sketch.id, a.lowFile.id FROM SketchRenderAsset a WHERE a.sketch.id IN :sketchIds "
            + "AND a.kind = com.scisketch.render.modal.RenderAssetKind.SLIDE AND a.position = 0 AND a.lowFile IS NOT NULL")
    List<Object[]> findFirstSlidePreviews(@Param("sketchIds") java.util.Collection<String> sketchIds);
}
