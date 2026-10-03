package com.scisketch.render.modal;

import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Low-resolution preview of one slide (or one graph) of a sketch, shown in the paginated
 * pickers (poster "From illustration" / "From graph", illustration Graphs panel).
 *
 * <p>Only the LOW preview is stored. Print-quality images are produced on demand at import
 * time at the resolution the user picks — nothing high-resolution is pre-rendered.</p>
 *
 * <p>Separate from {@link SketchMeta} on purpose: that table is wiped and re-inserted on every
 * save, so any file id kept there would be lost every autosave. This table is upserted by
 * {@code (sketch, kind, itemId)} and a row survives saves; {@code contentHash} decides whether
 * the preview needs re-rendering.</p>
 *
 * <p>System storage: {@code lowFile} is a {@link FileCategory#RENDITION} file (not billed to
 * anyone). Deleting a sketch cascades these rows in the database; the application deletes the
 * orphaned preview files itself (see {@code SketchController.deleteSketch}).</p>
 */
@Entity
@Table(name = "sketch_render_assets")
public class SketchRenderAsset {

    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sketch_id", nullable = false)
    private Sketch sketch;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RenderAssetKind kind;

    /** Slide id (scene-graph layer id) for SLIDE, graphs.id for GRAPH. */
    @Column(name = "item_id", nullable = false, length = 255)
    private String itemId;

    /** Denormalised slide title / graph name so the paginated list and its search need no join. */
    @Column(name = "item_name", length = 255)
    private String itemName;

    /** Slide order within the sketch; null for graphs. */
    private Integer position;

    /** Hash of the source (slide JSON / graph image) the current preview was rendered from. */
    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "low_file_id")
    private FileAsset lowFile;

    @Column(name = "low_width")
    private Integer lowWidth;

    @Column(name = "low_height")
    private Integer lowHeight;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private RenderAssetStatus status = RenderAssetStatus.PENDING;

    @Column(length = 1000)
    private String error;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public SketchRenderAsset() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public Sketch getSketch() { return sketch; }
    public void setSketch(Sketch sketch) { this.sketch = sketch; }

    public RenderAssetKind getKind() { return kind; }
    public void setKind(RenderAssetKind kind) { this.kind = kind; }

    public String getItemId() { return itemId; }
    public void setItemId(String itemId) { this.itemId = itemId; }

    public String getItemName() { return itemName; }
    public void setItemName(String itemName) { this.itemName = itemName; }

    public Integer getPosition() { return position; }
    public void setPosition(Integer position) { this.position = position; }

    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }

    public FileAsset getLowFile() { return lowFile; }
    public void setLowFile(FileAsset lowFile) { this.lowFile = lowFile; }

    public Integer getLowWidth() { return lowWidth; }
    public void setLowWidth(Integer lowWidth) { this.lowWidth = lowWidth; }

    public Integer getLowHeight() { return lowHeight; }
    public void setLowHeight(Integer lowHeight) { this.lowHeight = lowHeight; }

    public RenderAssetStatus getStatus() { return status; }
    public void setStatus(RenderAssetStatus status) { this.status = status; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
