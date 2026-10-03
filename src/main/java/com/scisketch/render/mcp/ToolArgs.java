package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** The validated arguments of one {@code tools/call} (or one item of an object-list argument), defaults applied. */
public final class ToolArgs {
    private final Map<String, Object> values;

    private ToolArgs(Map<String, Object> values) {
        this.values = values;
    }

    /** Validates {@code raw} (may be null/absent) against the declared args; rejects unknown names. */
    public static ToolArgs parse(List<ToolArg> declared, JsonNode raw) {
        if (raw != null && !raw.isNull() && !raw.isObject()) {
            throw new McpToolException("Arguments must be a JSON object.");
        }
        Map<String, ToolArg> byName = new HashMap<>();
        declared.forEach(a -> byName.put(a.name(), a));

        Map<String, Object> out = new HashMap<>();
        if (raw != null && raw.isObject()) {
            for (Iterator<String> it = raw.fieldNames(); it.hasNext();) {
                String field = it.next();
                ToolArg arg = byName.get(field);
                if (arg == null) throw new McpToolException("Unknown argument '" + field + "'.");
                JsonNode value = raw.get(field);
                if (value.isNull()) continue;
                out.put(field, arg.validate(value));
            }
        }
        for (ToolArg arg : declared) {
            if (out.containsKey(arg.name())) continue;
            if (arg.required()) throw new McpToolException("Missing required argument '" + arg.name() + "'.");
            if (arg.defaultValue() != null) out.put(arg.name(), arg.defaultValue());
        }
        return new ToolArgs(out);
    }

    public boolean has(String name) {
        return values.containsKey(name);
    }

    public String str(String name) {
        return (String) values.get(name);
    }

    /** The integer value, or null if the (optional, default-less) argument was not given. */
    public Integer integer(String name) {
        return (Integer) values.get(name);
    }

    public Double number(String name) {
        Object v = values.get(name);
        return v == null ? null : ((Number) v).doubleValue();
    }

    @SuppressWarnings("unchecked")
    public List<String> strings(String name) {
        return (List<String>) values.get(name);
    }

    @SuppressWarnings("unchecked")
    public List<ToolArgs> list(String name) {
        return (List<ToolArgs>) values.get(name);
    }

    /** The values of every id-typed argument, for the audit log ("which sketch was touched"). */
    static String idSummary(List<ToolArg> declared, ToolArgs args) {
        StringBuilder sb = new StringBuilder();
        for (ToolArg a : declared) {
            if (a.isId() && args.has(a.name())) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(a.name()).append('=').append(args.str(a.name()));
            }
        }
        return sb.toString();
    }
}
