package com.scisketch.render.repository;

import com.scisketch.render.modal.Note;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface NoteRepository extends JpaRepository<Note, String> {
    Optional<Note> findByIdAndUserId(String id, String userId);

    Optional<Note> findByUserIdAndClientCaptureId(String userId, String clientCaptureId);

    Optional<Note> findByUserIdAndContentHash(String userId, String contentHash);

    List<Note> findByIdInAndUserId(Collection<String> ids, String userId);

    long countByUserId(String userId);

    /** Notes in no notebook (the Inbox). */
    @Query("select count(n) from Note n where n.userId = :userId and not exists "
            + "(select 1 from NotebookNote nn where nn.id.noteId = n.id)")
    long countInbox(@Param("userId") String userId);
}
