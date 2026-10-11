package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A named snapshot of an illustration's saved document (all slides), private to the user who saved it.
 * The snapshot bytes live in a {@code files} row of category REVISION. {@code parentId} is the revision
 * the user's working copy was based on when this one was saved, so each revision carries the history of
 * the ones it came from. See {@code RevisionService}.
 */
@Entity
@Table(name = "sketch_revisions")
public class SketchRevision {

    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sketch_id", nullable = false)
    private Sketch sketch;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    @Column(name = "parent_id", length = 36)
    private String parentId;

    @Column(nullable = false, length = 80)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id", nullable = false)
    private FileAsset file;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "slide_count", nullable = false)
    private int slideCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private RevisionSource source;

    @Column(name = "source_label", length = 120)
    private String sourceLabel;

    @Column(name = "is_final", nullable = false)
    private boolean isFinal;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public SketchRevision() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Sketch getSketch() { return sketch; }
    public void setSketch(Sketch sketch) { this.sketch = sketch; }
    public Users getUser() { return user; }
    public void setUser(Users user) { this.user = user; }
    public String getParentId() { return parentId; }
    public void setParentId(String parentId) { this.parentId = parentId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public FileAsset getFile() { return file; }
    public void setFile(FileAsset file) { this.file = file; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public int getSlideCount() { return slideCount; }
    public void setSlideCount(int slideCount) { this.slideCount = slideCount; }
    public RevisionSource getSource() { return source; }
    public void setSource(RevisionSource source) { this.source = source; }
    public String getSourceLabel() { return sourceLabel; }
    public void setSourceLabel(String sourceLabel) { this.sourceLabel = sourceLabel; }
    public boolean isFinal() { return isFinal; }
    public void setFinal(boolean isFinal) { this.isFinal = isFinal; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
