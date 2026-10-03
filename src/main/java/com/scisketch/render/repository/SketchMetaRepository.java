package com.scisketch.render.repository;

import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchMeta;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface SketchMetaRepository extends JpaRepository<SketchMeta, String> {
    List<SketchMeta> findBySketch(Sketch sketch);

    @Query("SELECT sm FROM SketchMeta sm WHERE sm.sketch.id = :sketchId")
    List<SketchMeta> findBySketchId(@Param("sketchId") String sketchId);

    @Modifying
    @Transactional
    @Query("DELETE FROM SketchMeta sm WHERE sm.sketch.id = :sketchId")
    void deleteBySketchId(@Param("sketchId") String sketchId);

    /** Slide count per sketch for a batch of sketches (one query for a whole page of picker cards). */
    @Query("SELECT m.sketch.id, COUNT(m) FROM SketchMeta m WHERE m.sketch.id IN :sketchIds GROUP BY m.sketch.id")
    List<Object[]> countSlidesBySketchIds(@Param("sketchIds") java.util.Collection<String> sketchIds);
}
