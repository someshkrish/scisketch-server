package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "published_sketch_metrics")
public class PublishedSketchMetrics {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "published_sketch_id", nullable = false)
    private PublishedSketch publishedSketch;

    @Column(name = "like_count", nullable = false)
    private Integer likeCount = 0;

    @Column(name = "usage_count", nullable = false)
    private Integer usageCount = 0;

    @Column(name = "view_count", nullable = false)
    private Integer viewCount = 0;

    public PublishedSketchMetrics() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        if (likeCount == null) likeCount = 0;
        if (usageCount == null) usageCount = 0;
        if (viewCount == null) viewCount = 0;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public PublishedSketch getPublishedSketch() {
        return publishedSketch;
    }

    public void setPublishedSketch(PublishedSketch publishedSketch) {
        this.publishedSketch = publishedSketch;
    }

    public Integer getLikeCount() {
        return likeCount;
    }

    public void setLikeCount(Integer likeCount) {
        this.likeCount = likeCount;
    }

    public Integer getUsageCount() {
        return usageCount;
    }

    public void setUsageCount(Integer usageCount) {
        this.usageCount = usageCount;
    }

    public Integer getViewCount() {
        return viewCount;
    }

    public void setViewCount(Integer viewCount) {
        this.viewCount = viewCount;
    }
}
