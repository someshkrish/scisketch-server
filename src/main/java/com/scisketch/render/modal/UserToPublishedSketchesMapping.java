package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "user_published_sketches_mapping")
public class UserToPublishedSketchesMapping {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sketch_id", nullable = false)
    private Sketch sketch;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "published_sketch_id", nullable = false)
    private PublishedSketch publishedSketch;

    public UserToPublishedSketchesMapping() {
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

    public Users getUser() {
        return user;
    }

    public void setUser(Users user) {
        this.user = user;
    }

    public Sketch getSketch() {
        return sketch;
    }

    public void setSketch(Sketch sketch) {
        this.sketch = sketch;
    }

    public PublishedSketch getPublishedSketch() {
        return publishedSketch;
    }

    public void setPublishedSketch(PublishedSketch publishedSketch) {
        this.publishedSketch = publishedSketch;
    }
}
