package com.scisketch.render.repository;

import com.scisketch.render.modal.SketchNoteRef;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SketchNoteRefRepository extends JpaRepository<SketchNoteRef, String> {
    List<SketchNoteRef> findBySketchIdOrderByCreatedAtAsc(String sketchId);

    Optional<SketchNoteRef> findBySketchIdAndSlideIdAndNoteId(String sketchId, String slideId, String noteId);
}
