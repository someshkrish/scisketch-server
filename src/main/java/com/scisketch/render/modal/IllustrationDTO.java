package com.scisketch.render.modal;

import java.time.LocalDateTime;

/**
 * API response shape for a single Illustration.
 * thumbnailUrl / sceneGraphUrl are derived server-side from the s3Key so the
 * client never has to construct S3 paths itself.
 */
public record IllustrationDTO(
        String id,
        String name,
        String description,
        String s3Key,
        String thumbnailUrl,
        String sceneGraphUrl,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public static IllustrationDTO from(Illustration illustration, String apiBasePath) {
        String sceneKey = illustration.getS3Key();
        String thumbKey = illustration.getThumbnailKey();

        String sceneGraphUrl = (sceneKey != null && !sceneKey.isBlank())
                ? apiBasePath + sceneKey : null;

        // Use dedicated thumbnail key if available, otherwise fall back to scene graph key
        String thumbnailUrl = (thumbKey != null && !thumbKey.isBlank())
                ? apiBasePath + thumbKey
                : sceneGraphUrl; // graceful fallback until first thumbnail is generated

        return new IllustrationDTO(
                illustration.getId(),
                illustration.getName(),
                illustration.getDescription(),
                sceneKey,
                thumbnailUrl,
                sceneGraphUrl,
                illustration.getCreatedAt(),
                illustration.getUpdatedAt()
        );
    }
}
