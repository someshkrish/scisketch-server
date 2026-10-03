package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * One declared tool argument. The same declaration produces the JSON Schema advertised in
 * {@code tools/list} AND validates the arguments of {@code tools/call}, so the two can never drift.
 * Validation is strict: wrong type, out-of-range number, over-long string, control characters, a
 * malformed id or colour, or an unknown field is rejected before the tool runs.
 */
public final class ToolArg {
    /** Server-assigned ids are UUIDs or short slugs; anything else is not an id. */
    private static final Pattern ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    /** #RGB, #RRGGBB or #RRGGBBAA. Free-form CSS (url(), expressions, names) is never accepted. */
    private static final Pattern COLOR_PATTERN = Pattern.compile("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");
    /** Control characters other than tab, line feed and carriage return (CRLF is normal in CSV pasted from Windows). */
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t\\r]]");

    enum Kind { STRING, ID, INT, NUMBER, COLOR, ENUM, STRING_LIST, OBJECT_LIST }

    private final String name;
    private final String description;
    private final Kind kind;
    private final boolean required;
    private final double min;
    private final double max;
    private final Object defaultValue;
    private final List<String> values;
    private final boolean multiline;
    private final int minLength;
    private final int itemMaxLength;
    private final List<ToolArg> itemArgs;

    private ToolArg(String name, String description, Kind kind, boolean required, double min, double max,
            Object defaultValue, List<String> values, boolean multiline, int minLength, int itemMaxLength,
            List<ToolArg> itemArgs) {
        this.name = name;
        this.description = description;
        this.kind = kind;
        this.required = required;
        this.min = min;
        this.max = max;
        this.defaultValue = defaultValue;
        this.values = values;
        this.multiline = multiline;
        this.minLength = minLength;
        this.itemMaxLength = itemMaxLength;
        this.itemArgs = itemArgs;
    }

    // ---- factories -------------------------------------------------------------------------

    public static ToolArg id(String name, String description, boolean required) {
        return new ToolArg(name, description, Kind.ID, required, 0, 64, null, null, false, 1, 0, null);
    }

    /** Optional single-line string (control characters rejected). */
    public static ToolArg string(String name, String description, int maxLength) {
        return new ToolArg(name, description, Kind.STRING, false, 0, maxLength, null, null, false, 0, 0, null);
    }

    /** Required, non-blank single-line string. */
    public static ToolArg requiredString(String name, String description, int maxLength) {
        return new ToolArg(name, description, Kind.STRING, true, 0, maxLength, null, null, false, 1, 0, null);
    }

    /** Required, non-blank string that may contain newlines/tabs (slide text). */
    public static ToolArg requiredText(String name, String description, int maxLength) {
        return new ToolArg(name, description, Kind.STRING, true, 0, maxLength, null, null, true, 1, 0, null);
    }

    /** Optional string that may contain newlines/tabs. */
    public static ToolArg text(String name, String description, int maxLength) {
        return new ToolArg(name, description, Kind.STRING, false, 0, maxLength, null, null, true, 1, 0, null);
    }

    public static ToolArg integer(String name, String description, int min, int max, int defaultValue) {
        return new ToolArg(name, description, Kind.INT, false, min, max, defaultValue, null, false, 0, 0, null);
    }

    /** Optional integer with no default (absent stays null). */
    public static ToolArg optionalInteger(String name, String description, int min, int max) {
        return new ToolArg(name, description, Kind.INT, false, min, max, null, null, false, 0, 0, null);
    }

    public static ToolArg number(String name, String description, double min, double max, boolean required) {
        return new ToolArg(name, description, Kind.NUMBER, required, min, max, null, null, false, 0, 0, null);
    }

    public static ToolArg color(String name, String description) {
        return new ToolArg(name, description, Kind.COLOR, false, 0, 0, null, null, false, 0, 0, null);
    }

    /** {@code defaultValue} may be null (no default), otherwise it must be one of {@code values}. */
    public static ToolArg enumOf(String name, String description, String defaultValue, String... values) {
        return new ToolArg(name, description, Kind.ENUM, false, 0, 0, defaultValue, List.of(values), false, 0, 0, null);
    }

    public static ToolArg requiredEnum(String name, String description, String... values) {
        return new ToolArg(name, description, Kind.ENUM, true, 0, 0, null, List.of(values), false, 0, 0, null);
    }

    public static ToolArg stringList(String name, String description, int maxItems, int itemMaxLength) {
        return new ToolArg(name, description, Kind.STRING_LIST, false, 0, maxItems, null, null, false, 0, itemMaxLength, null);
    }

    /** A list of objects, each validated against {@code itemArgs}. */
    public static ToolArg objectList(String name, String description, int minItems, int maxItems, List<ToolArg> itemArgs) {
        return new ToolArg(name, description, Kind.OBJECT_LIST, minItems > 0, minItems, maxItems, null, null, false, 0, 0, itemArgs);
    }

    // ---- accessors --------------------------------------------------------------------------

    public String name() { return name; }

    public boolean required() { return required; }

    public Object defaultValue() { return defaultValue; }

    boolean isId() { return kind == Kind.ID; }

    // ---- schema ---------------------------------------------------------------------------------

    ObjectNode schema() {
        ObjectNode n = JsonNodeFactory.instance.objectNode();
        switch (kind) {
            case ID -> {
                n.put("type", "string");
                n.put("pattern", ID_PATTERN.pattern());
            }
            case STRING -> {
                n.put("type", "string");
                if (minLength > 0) n.put("minLength", minLength);
                n.put("maxLength", (int) max);
            }
            case INT -> {
                n.put("type", "integer");
                n.put("minimum", (int) min);
                n.put("maximum", (int) max);
                if (defaultValue != null) n.put("default", (Integer) defaultValue);
            }
            case NUMBER -> {
                n.put("type", "number");
                n.put("minimum", min);
                n.put("maximum", max);
            }
            case COLOR -> {
                n.put("type", "string");
                n.put("pattern", COLOR_PATTERN.pattern());
            }
            case ENUM -> {
                n.put("type", "string");
                ArrayNode arr = n.putArray("enum");
                values.forEach(arr::add);
                if (defaultValue != null) n.put("default", (String) defaultValue);
            }
            case STRING_LIST -> {
                n.put("type", "array");
                n.put("maxItems", (int) max);
                n.putObject("items").put("type", "string").put("maxLength", itemMaxLength);
            }
            case OBJECT_LIST -> {
                n.put("type", "array");
                if (min > 0) n.put("minItems", (int) min);
                n.put("maxItems", (int) max);
                n.set("items", objectSchema(itemArgs));
            }
        }
        n.put("description", description);
        return n;
    }

    /** JSON Schema for an object with the given declared fields (additionalProperties: false). */
    static ObjectNode objectSchema(List<ToolArg> args) {
        ObjectNode schema = JsonNodeFactory.instance.objectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");
        for (ToolArg a : args) {
            props.set(a.name(), a.schema());
            if (a.required()) required.add(a.name());
        }
        if (required.isEmpty()) schema.remove("required");
        schema.put("additionalProperties", false);
        return schema;
    }

    // ---- validation -------------------------------------------------------------------------------

    /** Returns the validated value; throws {@link McpToolException} with a message the model can act on. */
    Object validate(JsonNode v) {
        switch (kind) {
            case ID -> {
                if (!v.isTextual() || !ID_PATTERN.matcher(v.asText()).matches()) {
                    throw bad("must be an id like the ones returned by the list tools");
                }
                return v.asText();
            }
            case STRING -> {
                if (!v.isTextual()) throw bad("must be a string");
                String s = v.asText();
                if (s.length() > (int) max) throw bad("must be at most " + (int) max + " characters");
                if (minLength > 0 && s.isBlank()) throw bad("must not be blank");
                if (CONTROL_CHARS.matcher(s).find() || (!multiline && (s.indexOf('\n') >= 0 || s.indexOf('\t') >= 0 || s.indexOf('\r') >= 0))) {
                    throw bad("must not contain control characters" + (multiline ? "" : " or line breaks"));
                }
                return s;
            }
            case INT -> {
                if (!v.isIntegralNumber() || !v.canConvertToInt()) throw bad("must be an integer");
                int i = v.intValue();
                if (i < (int) min || i > (int) max) throw bad("must be between " + (int) min + " and " + (int) max);
                return i;
            }
            case NUMBER -> {
                if (!v.isNumber()) throw bad("must be a number");
                double d = v.doubleValue();
                if (Double.isNaN(d) || Double.isInfinite(d) || d < min || d > max) {
                    throw bad("must be between " + trim(min) + " and " + trim(max));
                }
                return d;
            }
            case COLOR -> {
                if (!v.isTextual() || !COLOR_PATTERN.matcher(v.asText()).matches()) {
                    throw bad("must be a hex colour like #1A2B3C");
                }
                return v.asText();
            }
            case ENUM -> {
                if (!v.isTextual() || !values.contains(v.asText())) throw bad("must be one of " + values);
                return v.asText();
            }
            case STRING_LIST -> {
                if (!v.isArray()) throw bad("must be an array of strings");
                if (v.size() > (int) max) throw bad("must have at most " + (int) max + " items");
                List<String> out = new ArrayList<>();
                for (JsonNode item : v) {
                    if (!item.isTextual() || item.asText().length() > itemMaxLength
                            || CONTROL_CHARS.matcher(item.asText()).find()) {
                        throw bad("items must be strings of at most " + itemMaxLength + " characters");
                    }
                    out.add(item.asText());
                }
                return out;
            }
            case OBJECT_LIST -> {
                if (!v.isArray()) throw bad("must be an array");
                if (v.size() < (int) min || v.size() > (int) max) {
                    throw bad("must have between " + (int) min + " and " + (int) max + " items");
                }
                List<ToolArgs> out = new ArrayList<>();
                int i = 0;
                for (JsonNode item : v) {
                    try {
                        out.add(ToolArgs.parse(itemArgs, item));
                    } catch (McpToolException e) {
                        throw new McpToolException("Invalid argument '" + name + "[" + i + "]': " + e.getMessage());
                    }
                    i++;
                }
                return out;
            }
        }
        throw new IllegalStateException();
    }

    /** A valid value for this argument -- used by tests that exercise every tool. */
    Object sampleJson() {
        return switch (kind) {
            case ID -> "no-such-id";
            case STRING -> "x";
            case INT -> (int) min;
            case NUMBER -> min;
            case COLOR -> "#112233";
            case ENUM -> values.get(0);
            case STRING_LIST -> List.of();
            case OBJECT_LIST -> List.of();
        };
    }

    private static String trim(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private McpToolException bad(String what) {
        return new McpToolException("'" + name + "' " + what + ".");
    }
}
