package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class SketchRevisionBaseId implements Serializable {

    @Column(name = "sketch_id", nullable = false, length = 36)
    private String sketchId;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    public SketchRevisionBaseId() {
    }

    public SketchRevisionBaseId(String sketchId, String userId) {
        this.sketchId = sketchId;
        this.userId = userId;
    }

    public String getSketchId() { return sketchId; }
    public String getUserId() { return userId; }

    @Override
    public boolean equals(Object o) {
        return o instanceof SketchRevisionBaseId other
                && Objects.equals(sketchId, other.sketchId) && Objects.equals(userId, other.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sketchId, userId);
    }
}
