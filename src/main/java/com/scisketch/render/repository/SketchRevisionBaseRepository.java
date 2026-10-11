package com.scisketch.render.repository;

import com.scisketch.render.modal.SketchRevisionBase;
import com.scisketch.render.modal.SketchRevisionBaseId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface SketchRevisionBaseRepository extends JpaRepository<SketchRevisionBase, SketchRevisionBaseId> {

    /** Moves every base pointer that points at {@code oldId} to {@code newId} (null clears it). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE SketchRevisionBase b SET b.revisionId = :newId WHERE b.revisionId = :oldId")
    int repoint(@Param("oldId") String oldId, @Param("newId") String newId);
}
