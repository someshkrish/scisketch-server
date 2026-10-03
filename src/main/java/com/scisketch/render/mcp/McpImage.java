package com.scisketch.render.mcp;

/** A tool result that is a picture: returned to the model as MCP image content plus a one-line caption. */
public record McpImage(byte[] png, String caption) {
}
