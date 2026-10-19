package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Says a note fed a slide of a sketch. {@code citation} is a frozen snapshot (title, source, authors, year, doi):
 * it survives the note being deleted, and it is all anyone but the note's owner ever sees of the note.
 */
@Entity
@Table(name = "sketch_note_refs")
public class SketchNoteRef {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "sketch_id", nullable = false, updatable = false, length = 36)
    private String sketchId;

    @Column(name = "note_id", length = 36)
    private String noteId;

    @Column(name = "slide_id", length = 100)
    private String slideId;

    @Column(nullable = false, columnDefinition = "text")
    private String citation;

    @Column(name = "created_by", nullable = false, updatable = false, length = 36)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public SketchNoteRef() {
    }

    public SketchNoteRef(String sketchId, String noteId, String slideId, String citation, String createdBy) {
        this.sketchId = sketchId;
        this.noteId = noteId;
        this.slideId = slideId;
        this.citation = citation;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public String getSketchId() { return sketchId; }
    public String getNoteId() { return noteId; }
    public String getSlideId() { return slideId; }
    public String getCitation() { return citation; }
    public String getCreatedBy() { return createdBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
