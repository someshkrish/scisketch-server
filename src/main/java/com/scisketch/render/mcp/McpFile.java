package com.scisketch.render.mcp;

/**
 * A tool result that is a text file (a {@code .diff}): returned as an MCP embedded resource, so a client can show
 * or save it as a file, plus a short text summary. With {@code inline} the file's text goes in the summary block
 * instead, for a client that doesn't surface embedded resources.
 */
public record McpFile(String uri, String mimeType, String text, String summary, boolean inline) {
}
