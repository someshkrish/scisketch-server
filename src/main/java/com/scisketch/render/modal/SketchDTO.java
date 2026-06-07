package com.scisketch.render.modal;

import java.time.LocalDateTime;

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
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        String folderId) {
    public static SketchDTO from(Sketch sketch, String apiBasePath) {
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

        return new SketchDTO(
                sketch.getId(),
                sketch.getName(),
                sketch.getDescription(),
                sceneKey,
                thumbnailUrl,
                sceneGraphUrl,
                sketch.getType(),
                sketch.getCreatedAt(),
                sketch.getUpdatedAt(),
                sketch.getFolder() != null ? sketch.getFolder().getId() : null);
    }
}
