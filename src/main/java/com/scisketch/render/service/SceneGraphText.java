package com.scisketch.render.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * An illustration document as stable, line-oriented text, so two versions can be compared with an ordinary
 * unified diff: slides in order, each slide's objects depth-first from its root, one line per property with the
 * properties sorted. Everything that is only bookkeeping (object {@code metadata} timestamps) is left out so an
 * untouched object never shows up as changed. A line longer than {@link #MAX_LINE} characters is shortened to
 * a prefix plus a short hash of the whole line, so a change anywhere in it still changes the line.
 */
public final class SceneGraphText {
    static final int MAX_LINE = 300;
    private static final Set<String> NODE_HEADER_FIELDS = Set.of("id", "type", "subType", "parent");

    private SceneGraphText() {
    }

    /** @param onlySlideId limits the text to one slide (and leaves out the document-level lines), or null for everything */
    public static String render(JsonNode doc, String onlySlideId) {
        List<String> lines = new ArrayList<>();
        if (onlySlideId == null) {
            lines.add("document");
            flatten(lines, "  ", scalarFields(doc, Set.of("layers")));
        }
        JsonNode layers = doc.path("layers");
        if (layers.isArray()) {
            for (JsonNode layer : layers) {
                if (onlySlideId != null && !onlySlideId.equals(layer.path("id").asText())) continue;
                slide(lines, layer);
            }
        }
        return String.join("\n", lines) + "\n";
    }

    /** True if the document has a slide with this id. */
    public static boolean hasSlide(JsonNode doc, String slideId) {
        for (JsonNode layer : doc.path("layers")) {
            if (slideId.equals(layer.path("id").asText())) return true;
        }
        return false;
    }

    private static void slide(List<String> lines, JsonNode layer) {
        lines.add("=== slide " + layer.path("id").asText() + " \"" + layer.path("title").asText("") + "\" ===");
        flatten(lines, "  ", scalarFields(layer, Set.of("id", "title", "sceneGraph")));

        JsonNode graph = layer.path("sceneGraph");
        JsonNode nodes = graph.path("nodes");
        if (!nodes.isObject()) return;
        Set<String> seen = new HashSet<>();
        walk(lines, nodes, graph.path("root").asText(""), seen);
        // objects no parent points at (shouldn't happen, but a diff must still show them)
        TreeMap<String, JsonNode> rest = new TreeMap<>();
        nodes.fields().forEachRemaining(e -> { if (!seen.contains(e.getKey())) rest.put(e.getKey(), e.getValue()); });
        for (Map.Entry<String, JsonNode> e : rest.entrySet()) {
            seen.add(e.getKey());
            node(lines, e.getKey(), e.getValue());
        }
    }

    private static void walk(List<String> lines, JsonNode nodes, String id, Set<String> seen) {
        JsonNode n = nodes.get(id);
        if (n == null || !seen.add(id)) return;
        node(lines, id, n);
        for (JsonNode child : n.path("children")) walk(lines, nodes, child.asText(), seen);
    }

    private static void node(List<String> lines, String id, JsonNode n) {
        String type = n.path("type").asText("?");
        String sub = n.path("subType").asText("");
        String parent = n.path("parent").isNull() || n.path("parent").isMissingNode() ? "-" : n.path("parent").asText();
        lines.add("node " + id + " " + type + (sub.isEmpty() ? "" : "/" + sub) + " parent=" + parent);
        TreeMap<String, JsonNode> fields = new TreeMap<>();
        n.fields().forEachRemaining(e -> { if (!NODE_HEADER_FIELDS.contains(e.getKey())) fields.put(e.getKey(), e.getValue()); });
        flatten(lines, "  ", fields);
    }

    private static TreeMap<String, JsonNode> scalarFields(JsonNode obj, Set<String> skip) {
        TreeMap<String, JsonNode> out = new TreeMap<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = obj.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            if (!skip.contains(e.getKey()) && !e.getValue().isContainerNode()) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** One line per leaf, as {@code a.b.c: <json>}; objects are flattened with dotted paths, arrays stay compact. */
    private static void flatten(List<String> lines, String indent, Map<String, JsonNode> fields) {
        for (Map.Entry<String, JsonNode> e : fields.entrySet()) flattenValue(lines, indent, e.getKey(), e.getValue());
    }

    private static void flattenValue(List<String> lines, String indent, String path, JsonNode value) {
        if (path.equals("metadata")) return;   // createdAt / modifiedAt: bookkeeping, not content
        if (value.isObject() && !value.isEmpty()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            value.fields().forEachRemaining(e -> sorted.put(e.getKey(), e.getValue()));
            for (Map.Entry<String, JsonNode> e : sorted.entrySet()) flattenValue(lines, indent, path + "." + e.getKey(), e.getValue());
            return;
        }
        lines.add(shorten(indent + path + ": " + value));
    }

    private static String shorten(String line) {
        if (line.length() <= MAX_LINE) return line;
        try {
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return line.substring(0, MAX_LINE - 12) + "…#" + HexFormat.of().formatHex(sha, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
