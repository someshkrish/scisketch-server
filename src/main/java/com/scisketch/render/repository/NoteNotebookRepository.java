package com.scisketch.render.repository;

import com.scisketch.render.modal.NoteNotebook;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NoteNotebookRepository extends JpaRepository<NoteNotebook, String> {
    Optional<NoteNotebook> findByIdAndUserId(String id, String userId);

    List<NoteNotebook> findByUserIdAndArchivedFalseOrderByNameAsc(String userId);

    Optional<NoteNotebook> findByUserIdAndNameIgnoreCase(String userId, String name);

    long countByUserId(String userId);
}
