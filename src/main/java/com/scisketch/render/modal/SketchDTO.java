package com.scisketch.render.modal;

import java.time.Instant;
import java.time.ZoneId;

/**
 * API response shape for a single Sketch (Illustration, Graph, or Poster).
 * thumbnailUrl / sceneGraphUrl are derived server-side from the s3Key so the
 * client never has to construct S3 paths itself.
 */
public record SketchDTO(
        String id,
        String name,
        String description,
        String s3Key,
        String thumbnailUrl,
        String sceneGraphUrl,
        Integer type,
        Instant createdAt,
        Instant updatedAt,
        String folderId,
        long graphCount) {
    public static SketchDTO from(Sketch sketch, String apiBasePath, long graphCount) {
        String sceneKey = sketch.getS3Key();
        String thumbKey = sketch.getThumbnailKey();

        String sceneGraphUrl = (sceneKey != null && !sceneKey.isBlank())
                ? apiBasePath + sceneKey
                : null;

        // Use dedicated thumbnail key if available, otherwise fall back to scene graph
        // key
        String thumbnailUrl = (thumbKey != null && !thumbKey.isBlank())
                ? apiBasePath + thumbKey
                : sceneGraphUrl; // graceful fallback until first thumbnail is generated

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
                sceneKey,
                thumbnailUrl,
                sceneGraphUrl,
                sketch.getType(),
                createdAtInstant,
                updatedAtInstant,
                sketch.getFolder() != null ? sketch.getFolder().getId() : null,
                graphCount);
    }
}
