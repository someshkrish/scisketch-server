package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** Membership of a note in a notebook (many to many). */
@Entity
@Table(name = "notebook_notes")
public class NotebookNote {
    @EmbeddedId
    private NotebookNoteId id;

    @Column(nullable = false)
    private int position;

    @Column(name = "added_at", nullable = false, updatable = false)
    private LocalDateTime addedAt;

    public NotebookNote() {
    }

    public NotebookNote(String notebookId, String noteId, int position) {
        this.id = new NotebookNoteId(notebookId, noteId);
        this.position = position;
        this.addedAt = LocalDateTime.now();
    }

    public NotebookNoteId getId() { return id; }
    public int getPosition() { return position; }
    public LocalDateTime getAddedAt() { return addedAt; }
}
