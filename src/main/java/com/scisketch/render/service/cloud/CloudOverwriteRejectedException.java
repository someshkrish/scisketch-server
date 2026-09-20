package com.scisketch.render.service.cloud;

/** The provider refused an in-place content update (unsupported conversion / permission); caller falls back to create-new. */
public class CloudOverwriteRejectedException extends RuntimeException {
    public CloudOverwriteRejectedException() {
        super("Cloud provider rejected the in-place update");
    }
}
