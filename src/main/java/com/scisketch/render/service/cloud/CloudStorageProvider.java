package com.scisketch.render.service.cloud;

import com.scisketch.render.modal.CloudProvider;

/** One cloud drive (Google Drive, OneDrive). Implementations use fixed provider hosts only. */
public interface CloudStorageProvider {
    CloudProvider provider();

    /** Creates a file in {@code folderId}. {@code convertToNative} asks the provider to convert (Drive: PPTX → Slides). */
    CloudFile create(String accessToken, String folderId, String name, String contentType,
                     byte[] data, boolean convertToNative);

    /** Replaces the content of an existing file we created earlier. */
    CloudFile overwrite(String accessToken, String fileId, String contentType, byte[] data);

    /** Best-effort: never throws. */
    void trashQuietly(String accessToken, String fileId);

    /** Creates a folder under {@code parentId} (null = the drive root). */
    default CloudFolder createFolder(String accessToken, String parentId, String name) {
        throw new UnsupportedOperationException("Folder creation is not supported for " + provider());
    }

    /** Folder browsing for providers whose picker is our own UI (OneDrive); parentId null = the drive root. */
    default CloudFolderListing listFolders(String accessToken, String parentId) {
        throw new UnsupportedOperationException("Folder browsing is not supported for " + provider());
    }
}
