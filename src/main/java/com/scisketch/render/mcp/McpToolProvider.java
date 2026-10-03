package com.scisketch.render.mcp;

import java.util.List;

/** A Spring bean contributing tools to the MCP endpoint; {@link McpToolRegistry} gathers them all. */
public interface McpToolProvider {
    List<McpTool> tools();
}
