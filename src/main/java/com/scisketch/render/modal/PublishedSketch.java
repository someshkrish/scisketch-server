package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "published_sketches")
public class PublishedSketch {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sketch_id", nullable = false)
    private Sketch sketch;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "sketch_path", nullable = false, length = 1000)
    private String sketchPath;

    @Column(name = "thumbnail_path", nullable = false, length = 1000)
    private String thumbnailPath;

    @Column(name = "demo_path", nullable = true, length = 1000)
    private String demoPath;

    @Column(nullable = false)
    private Integer type = 1;

    @Column(length = 100)
    private String category;

    @OneToOne(mappedBy = "publishedSketch", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private PublishedSketchMeta meta;

    @OneToOne(mappedBy = "publishedSketch", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private PublishedSketchMetrics metrics;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public PublishedSketch() {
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

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Sketch getSketch() {
        return sketch;
    }

    public void setSketch(Sketch sketch) {
        this.sketch = sketch;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSketchPath() {
        return sketchPath;
    }

    public void setSketchPath(String sketchPath) {
        this.sketchPath = sketchPath;
    }

    public String getThumbnailPath() {
        return thumbnailPath;
    }

    public void setThumbnailPath(String thumbnailPath) {
        this.thumbnailPath = thumbnailPath;
    }

    public String getDemoPath() {
        return demoPath;
    }

    public void setDemoPath(String demoPath) {
        this.demoPath = demoPath;
    }

    public Integer getType() {
        return type;
    }

    public void setType(Integer type) {
        this.type = type;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public PublishedSketchMeta getMeta() {
        return meta;
    }

    public void setMeta(PublishedSketchMeta meta) {
        this.meta = meta;
    }

    public PublishedSketchMetrics getMetrics() {
        return metrics;
    }

    public void setMetrics(PublishedSketchMetrics metrics) {
        this.metrics = metrics;
    }
}
