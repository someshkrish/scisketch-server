package com.scisketch.render.service.cloud;

/** The destination folder no longer exists or is no longer accessible. */
public class CloudFolderNotFoundException extends RuntimeException {
    public CloudFolderNotFoundException() {
        super("Cloud folder not found");
    }
}
