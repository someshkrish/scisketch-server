package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

/** Composite key of {@link SketchFileRef}: a sketch references a given file at most once. */
@Embeddable
public class SketchFileRefId implements Serializable {

    @Column(name = "sketch_id", nullable = false, length = 36)
    private String sketchId;

    @Column(name = "file_id", nullable = false, length = 36)
    private String fileId;

    public SketchFileRefId() {
    }

    public SketchFileRefId(String sketchId, String fileId) {
        this.sketchId = sketchId;
        this.fileId = fileId;
    }

    public String getSketchId() {
        return sketchId;
    }

    public String getFileId() {
        return fileId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SketchFileRefId that)) return false;
        return Objects.equals(sketchId, that.sketchId) && Objects.equals(fileId, that.fileId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sketchId, fileId);
    }
}
