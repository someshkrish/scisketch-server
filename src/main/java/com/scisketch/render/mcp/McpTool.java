package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * One MCP tool. {@code scope} is the API-token scope the caller must hold (see {@code ApiScope});
 * a token without it neither sees the tool in {@code tools/list} nor can call it. Every tool added
 * so far is read-only; a write tool must set {@code readOnly=false} and use a {@code :write} scope.
 */
public record McpTool(
        String name,
        String title,
        String description,
        String scope,
        boolean readOnly,
        boolean destructive,
        boolean heavy,
        List<ToolArg> args,
        Handler handler) {

    @FunctionalInterface
    public interface Handler {
        /** Returns any JSON-serialisable value. Throw {@link McpToolException} for a user-facing failure. */
        Object call(McpCaller caller, ToolArgs args) throws Exception;
    }

    public static McpTool readOnly(String name, String title, String description, String scope,
            List<ToolArg> args, Handler handler) {
        return new McpTool(name, title, description, scope, true, false, false, args, handler);
    }

    /**
     * A tool that changes data. {@code scope} must be a {@code :write} or {@code :delete} scope.
     * {@code destructive=true} (overwrites or removes existing content) makes MCP clients ask the user
     * before running it; purely additive tools (create) pass false.
     */
    public static McpTool write(String name, String title, String description, String scope, boolean destructive,
            List<ToolArg> args, Handler handler) {
        return new McpTool(name, title, description, scope, false, destructive, false, args, handler);
    }

    /** The same tool, flagged as expensive (renders): it draws on the tighter "heavy" rate-limit bucket. */
    public McpTool asHeavy() {
        return new McpTool(name, title, description, scope, readOnly, destructive, true, args, handler);
    }

    ObjectNode inputSchema() {
        return ToolArg.objectSchema(args);
    }

    ObjectNode descriptor() {
        ObjectNode n = JsonNodeFactory.instance.objectNode();
        n.put("name", name);
        n.put("title", title);
        n.put("description", description);
        n.set("inputSchema", inputSchema());
        ObjectNode ann = n.putObject("annotations");
        ann.put("title", title);
        ann.put("readOnlyHint", readOnly);
        ann.put("destructiveHint", destructive);
        ann.put("idempotentHint", readOnly);
        ann.put("openWorldHint", false);
        return n;
    }
}
