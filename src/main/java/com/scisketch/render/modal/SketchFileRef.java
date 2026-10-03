package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * "This sketch's scene graph points at this file." One row per (sketch, file).
 *
 * <p>Why it exists: {@code FileService.requireOwned} only lets a file's owner (or anyone, if
 * public) read it, so the images inside a shared sketch were unreadable to everyone but the
 * owner. {@code FileAccessService.requireReadable} additionally allows a file when it is listed
 * here for a sketch the caller can VIEW — files inherit access from the sketches that contain
 * them, and the sharing decision itself stays in {@code AccessControlService}.</p>
 *
 * <p>Maintained, never edited by hand: {@code SketchFileRefService} rebuilds a sketch's rows
 * on every scene-graph save. Stores plain ids rather than entity relations — these rows are
 * only ever looked up by id and are cascade-deleted by the database (see
 * {@code V11__render_assets_and_file_refs.sql}).</p>
 */
@Entity
@Table(name = "sketch_file_refs")
public class SketchFileRef {

    @EmbeddedId
    private SketchFileRefId id;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public SketchFileRef() {
    }

    public SketchFileRef(String sketchId, String fileId) {
        this.id = new SketchFileRefId(sketchId, fileId);
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public SketchFileRefId getId() {
        return id;
    }

    public String getSketchId() {
        return id.getSketchId();
    }

    public String getFileId() {
        return id.getFileId();
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
