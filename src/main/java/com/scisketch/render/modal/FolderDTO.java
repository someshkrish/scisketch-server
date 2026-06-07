package com.scisketch.render.modal;

import java.time.LocalDateTime;

public record FolderDTO(
        String id,
        String name,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
    public static FolderDTO from(Folder folder) {
        return new FolderDTO(
                folder.getId(),
                folder.getName(),
                folder.getCreatedAt(),
                folder.getUpdatedAt());
    }
}
