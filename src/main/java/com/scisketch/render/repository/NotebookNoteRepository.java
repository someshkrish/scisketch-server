package com.scisketch.render.repository;

import com.scisketch.render.modal.NotebookNote;
import com.scisketch.render.modal.NotebookNoteId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface NotebookNoteRepository extends JpaRepository<NotebookNote, NotebookNoteId> {
    long countByIdNotebookId(String notebookId);

    List<NotebookNote> findByIdNoteId(String noteId);

    List<NotebookNote> findByIdNoteIdIn(Collection<String> noteIds);

    /** [notebookId, number of notes] for each of the given notebooks that has at least one. */
    @Query("select nn.id.notebookId, count(nn) from NotebookNote nn where nn.id.notebookId in :ids group by nn.id.notebookId")
    List<Object[]> countPerNotebook(@Param("ids") Collection<String> notebookIds);
}
