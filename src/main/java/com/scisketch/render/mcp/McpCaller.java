package com.scisketch.render.mcp;

/**
 * Who is calling a tool: the user the API token acts as, plus the token itself. Most tools only need
 * {@link #userId()}; tools that record who did something (saved revisions) use {@link #tokenId()} and
 * {@link #tokenName()} (the name the user gave the key, e.g. "Claude Code laptop").
 */
public record McpCaller(String userId, String tokenId, String tokenName) {
}
