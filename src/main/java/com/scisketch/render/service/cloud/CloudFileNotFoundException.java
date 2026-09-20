package com.scisketch.render.service.cloud;

/** The file we were about to overwrite no longer exists (deleted or moved by the user). */
public class CloudFileNotFoundException extends RuntimeException {
    public CloudFileNotFoundException() {
        super("Cloud file not found");
    }
}
