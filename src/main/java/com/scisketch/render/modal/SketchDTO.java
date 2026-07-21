package com.scisketch.render.modal;

import java.time.Instant;
import java.time.ZoneId;

/**
 * API response shape for a single Sketch (Illustration, Graph, or Poster).
 * thumbnailUrl / sceneGraphUrl are derived server-side from the file's id so
 * the client never has to construct S3 paths itself.
 */
public record SketchDTO(
        String id,
        String name,
        String description,
        String fileId,
        String thumbnailUrl,
        String sceneGraphUrl,
        Integer type,
        Instant createdAt,
        Instant updatedAt,
        String folderId,
        long graphCount) {
    public static SketchDTO from(Sketch sketch, String apiBasePath, long graphCount) {
        String fileId = sketch.getFile() != null ? sketch.getFile().getId() : null;
        String thumbnailFileId = sketch.getThumbnailFile() != null ? sketch.getThumbnailFile().getId() : null;

        String sceneGraphUrl = fileId != null ? apiBasePath + fileId : null;
        String thumbnailUrl = thumbnailFileId != null ? apiBasePath + thumbnailFileId : null;

        Instant createdAtInstant = sketch.getCreatedAt() != null
                ? sketch.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant()
                : null;
        Instant updatedAtInstant = sketch.getUpdatedAt() != null
                ? sketch.getUpdatedAt().atZone(ZoneId.systemDefault()).toInstant()
                : null;

        return new SketchDTO(
                sketch.getId(),
                sketch.getName(),
                sketch.getDescription(),
                fileId,
                thumbnailUrl,
                sceneGraphUrl,
                sketch.getType(),
                createdAtInstant,
                updatedAtInstant,
                sketch.getFolder() != null ? sketch.getFolder().getId() : null,
                graphCount);
    }
}
