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
}
