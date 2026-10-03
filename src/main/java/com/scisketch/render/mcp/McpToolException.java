package com.scisketch.render.mcp;

/** A tool-level failure whose message is safe and useful to show the model (returned as {@code isError}). */
public class McpToolException extends RuntimeException {
    public McpToolException(String message) {
        super(message);
    }
}
