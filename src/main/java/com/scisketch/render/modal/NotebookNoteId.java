package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class NotebookNoteId implements Serializable {
    @Column(name = "notebook_id", length = 36)
    private String notebookId;

    @Column(name = "note_id", length = 36)
    private String noteId;

    public NotebookNoteId() {
    }

    public NotebookNoteId(String notebookId, String noteId) {
        this.notebookId = notebookId;
        this.noteId = noteId;
    }

    public String getNotebookId() { return notebookId; }
    public String getNoteId() { return noteId; }

    @Override
    public boolean equals(Object o) {
        return o instanceof NotebookNoteId other
                && Objects.equals(notebookId, other.notebookId) && Objects.equals(noteId, other.noteId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(notebookId, noteId);
    }
}
