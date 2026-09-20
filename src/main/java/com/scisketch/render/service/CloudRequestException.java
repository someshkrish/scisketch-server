package com.scisketch.render.service;

/** A cloud-export problem with a stable machine-readable code the client maps to a message. */
public class CloudRequestException extends RuntimeException {
    private final int status;
    private final String code;

    public CloudRequestException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() { return status; }

    public String getCode() { return code; }
}
