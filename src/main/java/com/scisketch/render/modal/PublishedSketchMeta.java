package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "published_sketch_meta")
public class PublishedSketchMeta {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "published_sketch_id", nullable = false)
    private PublishedSketch publishedSketch;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(columnDefinition = "TEXT")
    private String acknowledgements;

    @Column(name = "references_text", columnDefinition = "TEXT")
    private String referencesText;

    public PublishedSketchMeta() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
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

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getAcknowledgements() {
        return acknowledgements;
    }

    public void setAcknowledgements(String acknowledgements) {
        this.acknowledgements = acknowledgements;
    }

    public String getReferencesText() {
        return referencesText;
    }

    public void setReferencesText(String referencesText) {
        this.referencesText = referencesText;
    }
}
