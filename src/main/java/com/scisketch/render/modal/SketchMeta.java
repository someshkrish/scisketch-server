package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "sketch_meta")
public class SketchMeta {
    @Id
    @Column(name = "meta_id", nullable = false, updatable = false, length = 36)
    private String metaId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sketch_id", nullable = false)
    private Sketch sketch;

    @Column(name = "slide_name", nullable = false, length = 255)
    private String slideName;

    @Column(name = "slide_id", nullable = false, length = 255)
    private String slideId;

    public SketchMeta() {
    }

    @PrePersist
    protected void onCreate() {
        if (metaId == null || metaId.isBlank()) {
            metaId = UUID.randomUUID().toString();
        }
    }

    public String getMetaId() {
        return metaId;
    }

    public void setMetaId(String metaId) {
        this.metaId = metaId;
    }

    public Sketch getSketch() {
        return sketch;
    }

    public void setSketch(Sketch sketch) {
        this.sketch = sketch;
    }

    public String getSlideName() {
        return slideName;
    }

    public void setSlideName(String slideName) {
        this.slideName = slideName;
    }

    public String getSlideId() {
        return slideId;
    }

    public void setSlideId(String slideId) {
        this.slideId = slideId;
    }
}
