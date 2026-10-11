package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * "What is this user's working copy of this sketch based on?" -- one row per (sketch, user). The next
 * revision the user saves takes {@code revisionId} as its parent. Set on save and on restore. Plain ids
 * rather than relations: the rows are only looked up by key and cascade-deleted by the database.
 */
@Entity
@Table(name = "sketch_revision_base")
public class SketchRevisionBase {

    @EmbeddedId
    private SketchRevisionBaseId id;

    @Column(name = "revision_id", length = 36)
    private String revisionId;

    public SketchRevisionBase() {
    }

    public SketchRevisionBase(String sketchId, String userId, String revisionId) {
        this.id = new SketchRevisionBaseId(sketchId, userId);
        this.revisionId = revisionId;
    }

    public SketchRevisionBaseId getId() { return id; }
    public String getRevisionId() { return revisionId; }
    public void setRevisionId(String revisionId) { this.revisionId = revisionId; }
}
