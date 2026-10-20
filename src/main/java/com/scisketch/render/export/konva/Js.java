package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Iterator;
import java.util.Map;

/**
 * JavaScript semantics for the translator, so the port of the editor's renderer (client {@code ShapeUtils.jsx}) can stay a
 * line-by-line transcription: {@code a || b} is {@link #or}, {@code a ?? b} is {@link #nullish}, {@code undefined} is
 * {@link #UNDEFINED} (a JSON key set to it is removed), {@code {...a, ...b}} is {@link #assign}.
 */
final class Js {
    static final JsonNodeFactory F = JsonNodeFactory.instance;
    /** JS {@code undefined}: assigning it to a key deletes the key (like a later spread of {@code {k: undefined}}). */
    static final JsonNode UNDEFINED = MissingNode.getInstance();

    private Js() {
    }

    static boolean isUndefined(JsonNode n) {
        return n == null || n.isMissingNode();
    }

    /** JS {@code x == null}: undefined or null. */
    static boolean isNullish(JsonNode n) {
        return n == null || n.isMissingNode() || n.isNull();
    }

    /** JS truthiness. */
    static boolean truthy(JsonNode n) {
        if (isNullish(n)) return false;
        if (n.isBoolean()) return n.booleanValue();
        if (n.isNumber()) return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        if (n.isTextual()) return !n.textValue().isEmpty();
        return true; // objects and arrays
    }

    /** JS {@code a || b}. */
    static JsonNode or(JsonNode a, JsonNode b) {
        return truthy(a) ? a : b;
    }

    static JsonNode or(JsonNode a, double b) {
        return truthy(a) ? a : num(b);
    }

    static JsonNode or(JsonNode a, String b) {
        return truthy(a) ? a : F.textNode(b);
    }

    /** JS {@code a ?? b}. */
    static JsonNode nullish(JsonNode a, JsonNode b) {
        return isNullish(a) ? b : a;
    }

    static JsonNode nullish(JsonNode a, double b) {
        return isNullish(a) ? num(b) : a;
    }

    /** JS {@code Number(x)}: numbers as is, numeric strings parsed, null/false as 0, true as 1, anything else NaN. */
    static double toNumber(JsonNode n) {
        if (n == null || n.isMissingNode()) return Double.NaN;
        if (n.isNull()) return 0;
        if (n.isNumber()) return n.doubleValue();
        if (n.isBoolean()) return n.booleanValue() ? 1 : 0;
        if (n.isTextual()) {
            String s = n.textValue().trim();
            if (s.isEmpty()) return 0;
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        }
        return Double.NaN;
    }

    static boolean isFinite(double d) {
        return !Double.isNaN(d) && !Double.isInfinite(d);
    }

    /** {@code Number(x)} where it is finite, else {@code dflt} (the editor's "Number.isFinite(Number(x)) ? Number(x) : dflt"). */
    static double finiteOr(JsonNode n, double dflt) {
        double d = toNumber(n);
        return isFinite(d) ? d : dflt;
    }

    /** A numeric value as the tidiest JSON number (whole values without a ".0"). */
    static JsonNode num(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return F.nullNode();
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return F.numberNode((long) d);
        return F.numberNode(d);
    }

    static JsonNode text(String s) {
        return s == null ? UNDEFINED : F.textNode(s);
    }

    /** Property read that yields UNDEFINED when absent. */
    static JsonNode get(JsonNode o, String key) {
        if (o == null || !o.isObject()) return UNDEFINED;
        JsonNode v = o.get(key);
        return v == null ? UNDEFINED : v;
    }

    /** {@code o?.a?.b}. */
    static JsonNode get(JsonNode o, String a, String b) {
        return get(get(o, a), b);
    }

    static double d(JsonNode n) {
        return toNumber(n);
    }

    static boolean isString(JsonNode n) {
        return n != null && n.isTextual();
    }

    static String str(JsonNode n, String dflt) {
        return isString(n) ? n.textValue() : dflt;
    }

    /** {@code obj.key = value}, where UNDEFINED removes the key. */
    static void set(ObjectNode o, String key, JsonNode value) {
        if (isUndefined(value)) o.remove(key);
        else o.set(key, value);
    }

    static void set(ObjectNode o, String key, double value) {
        o.set(key, num(value));
    }

    static void set(ObjectNode o, String key, String value) {
        if (value == null) o.remove(key);
        else o.put(key, value);
    }

    static void set(ObjectNode o, String key, boolean value) {
        o.put(key, value);
    }

    /** {@code { ...target, ...source }} into {@code target}: UNDEFINED values in source delete the key. */
    static ObjectNode assign(ObjectNode target, ObjectNode source) {
        Iterator<Map.Entry<String, JsonNode>> it = source.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            set(target, e.getKey(), e.getValue());
        }
        return target;
    }

    static ObjectNode obj() {
        return F.objectNode();
    }

    static ArrayNode arr(double... values) {
        ArrayNode a = F.arrayNode();
        for (double v : values) a.add(num(v));
        return a;
    }

    static ArrayNode arr(java.util.List<Double> values) {
        ArrayNode a = F.arrayNode();
        for (double v : values) a.add(num(v));
        return a;
    }

    /** A copy of {@code o} with an attribute-level override map applied. */
    static ObjectNode copy(ObjectNode o) {
        return o.deepCopy();
    }
}
