package com.scisketch.render.modal;

import java.time.Instant;
import java.time.ZoneId;

public record FolderDTO(
        String id,
        String name,
        Instant createdAt,
        Instant updatedAt) {
    public static FolderDTO from(Folder folder) {
        Instant createdAtInstant = folder.getCreatedAt() != null
                ? folder.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant()
                : null;
        Instant updatedAtInstant = folder.getUpdatedAt() != null
                ? folder.getUpdatedAt().atZone(ZoneId.systemDefault()).toInstant()
                : null;

        return new FolderDTO(
                folder.getId(),
                folder.getName(),
                createdAtInstant,
                updatedAtInstant);
    }
}
