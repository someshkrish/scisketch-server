package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Boils a (possibly huge) scene graph down to a small outline for the model.
 *
 * <p>Saved files come in two shapes, both with a <em>normalised</em> node store ({@code nodes} is an
 * object keyed by node id; children refer to ids):</p>
 * <ul>
 *   <li>illustration: {@code { layers: [{ id, title, sceneGraph: { root, nodes } }] }} (one graph per slide)</li>
 *   <li>poster: {@code { sceneGraph: { root, nodes }, layoutState, ... }} (a single graph)</li>
 * </ul>
 * <p>A legacy array form ({@code nodes: [...]} with nested child objects) is tolerated. The server
 * stores the blob opaquely, so this never throws: anything unrecognised just counts as zero nodes.</p>
 */
final class SceneGraphSummarizer {
    private static final int MAX_TEXT_SAMPLES = 20;
    private static final int MAX_SLIDES = 50;
    private static final int MAX_DEPTH = 40;

    private SceneGraphSummarizer() {
    }

    static Map<String, Object> summarize(JsonNode root) {
        Accumulator acc = new Accumulator();
        List<Map<String, Object>> slides = new ArrayList<>();
        int total = 0;

        JsonNode layers = root.path("layers");
        if (layers.isArray() && layers.size() > 0) {
            for (JsonNode layer : layers) {
                Map<String, Integer> into = new LinkedHashMap<>();
                int n = countGraph(layer.has("sceneGraph") ? layer.get("sceneGraph") : layer, into, acc);
                total += n;
                Map<String, Object> slide = new LinkedHashMap<>();
                slide.put("position", slides.size() + 1);
                slide.put("id", McpBounds.text(layer, "id", 80));
                String title = McpBounds.text(layer, "title", 120);
                slide.put("title", title != null ? title : McpBounds.text(layer, "name", 120));
                slide.put("colour", McpBounds.text(layer, "colour", 20));
                JsonNode w = layer.path("width").isNumber() ? layer.get("width") : root.path("width");
                JsonNode h = layer.path("height").isNumber() ? layer.get("height") : root.path("height");
                slide.put("width", w.isNumber() ? w.numberValue() : null);
                slide.put("height", h.isNumber() ? h.numberValue() : null);
                slide.put("nodeCount", n);
                slide.put("nodeTypes", into);
                slides.add(slide);
            }
        } else {
            total = countGraph(root.has("sceneGraph") ? root.get("sceneGraph") : root, new LinkedHashMap<>(), acc);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", McpBounds.text(root, "name", 120));
        String version = McpBounds.text(root, "version", 20);
        out.put("version", version != null ? version : McpBounds.text(root.path("metadata"), "version", 20));
        out.put("width", root.path("width").isNumber() ? root.get("width").numberValue() : null);
        out.put("height", root.path("height").isNumber() ? root.get("height").numberValue() : null);
        out.put("slideCount", slides.size());
        out.put("slides", McpBounds.cap(slides, MAX_SLIDES));
        out.put("slidesOmitted", McpBounds.omitted(slides.size(), MAX_SLIDES));
        out.put("totalNodes", total);
        out.put("nodeTypes", acc.nodeTypes);
        out.put("nodeSubTypes", acc.nodeSubTypes);
        out.put("imageCount", acc.imageCount);
        List<String> texts = acc.texts.stream().limit(MAX_TEXT_SAMPLES).map(t -> McpBounds.clip(t, 120)).toList();
        out.put("textSamples", texts);
        out.put("textSamplesOmitted", McpBounds.omitted(acc.texts.size(), MAX_TEXT_SAMPLES));
        return out;
    }

    private static final class Accumulator {
        final Map<String, Integer> nodeTypes = new LinkedHashMap<>();
        final Map<String, Integer> nodeSubTypes = new LinkedHashMap<>();
        final List<String> texts = new ArrayList<>();
        int imageCount;
    }

    /** Counts every content node in one graph, whether {@code nodes} is a keyed object (normal) or an array (legacy). */
    private static int countGraph(JsonNode graph, Map<String, Integer> into, Accumulator acc) {
        JsonNode nodes = graph.path("nodes");
        int[] count = {0};
        if (nodes.isArray()) {
            nodes.forEach(n -> visit(n, 0, into, acc, count));
        } else if (nodes.isObject()) {
            for (Iterator<JsonNode> it = nodes.elements(); it.hasNext();) visit(it.next(), 0, into, acc, count);
        }
        return count[0];
    }

    private static void visit(JsonNode node, int depth, Map<String, Integer> into, Accumulator acc, int[] count) {
        if (depth > MAX_DEPTH || !node.isObject() || node.isEmpty()) return;
        count[0] += countNode(node, into, acc);
        JsonNode children = node.path("children");
        if (children.isArray()) {
            for (JsonNode child : children) if (child.isObject()) visit(child, depth + 1, into, acc, count);
        }
    }

    private static int countNode(JsonNode node, Map<String, Integer> into, Accumulator acc) {
        String type = node.path("type").isTextual() ? node.get("type").asText() : null;
        if (type == null || type.equals("root")) return 0; // the structural root is not content
        into.merge(type, 1, Integer::sum);
        acc.nodeTypes.merge(type, 1, Integer::sum);
        if (node.path("subType").isTextual()) acc.nodeSubTypes.merge(node.get("subType").asText(), 1, Integer::sum);
        if (type.toLowerCase().contains("image")) acc.imageCount++;
        String text = textOf(node);
        if (text != null && acc.texts.size() < MAX_TEXT_SAMPLES * 4) acc.texts.add(text);
        return 1;
    }

    /** Text lives directly on illustration text nodes ({@code text}) and under {@code properties.text} on poster ones. */
    private static String textOf(JsonNode node) {
        JsonNode candidate = node.path("text").isTextual() ? node.get("text") : node.path("properties").path("text");
        return candidate.isTextual() && !candidate.asText().isBlank() ? candidate.asText().trim() : null;
    }
}
