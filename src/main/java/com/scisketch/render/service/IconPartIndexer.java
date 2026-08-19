package com.scisketch.render.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Phase 11g -- walks a published icon artifact's node tree for parts marked
 * in 11f (a {@code group} node with {@code properties.isPart == true} and a
 * non-blank {@code properties.name}). Called at every write to an icon's
 * bytes (publish and republish) so {@code icon_parts} can be wholly
 * replaced -- see the invariant note on {@code AdminIconController}.
 *
 * <p>An icon's bytes are either a raw SVG upload or a
 * {@link SymbolUtils#ICON_ARTIFACT_FORMAT} JSON artifact -- this class must
 * handle both without throwing, since "not an artifact" is the normal case
 * for a raw SVG, not an error. An indexing failure must never fail the
 * publish itself, so every failure mode here returns an empty list rather
 * than propagating.</p>
 */
@Service
public class IconPartIndexer {

    private static final Logger log = LoggerFactory.getLogger(IconPartIndexer.class);
    private static final String ARTIFACT_FORMAT = "scisketch-icon@1";
    private static final int MAX_DEPTH = 64;
    private static final int MAX_PARTS = 200;
    private static final long MAX_BYTES = 5L * 1024 * 1024;

    private final ObjectMapper objectMapper;

    public IconPartIndexer() {
        this.objectMapper = new ObjectMapper();
    }

    public record ParsedPart(String nodeId, String name, String slug, int sortOrder) {
    }

    public List<ParsedPart> parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            return List.of();
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(bytes);
        } catch (Exception e) {
            // Not JSON at all -- a raw SVG upload, the normal case, not an error.
            return List.of();
        }
        if (root == null || !root.isObject()) {
            return List.of();
        }

        JsonNode formatNode = root.get("format");
        if (formatNode == null || !ARTIFACT_FORMAT.equals(formatNode.asText())) {
            log.warn("Icon bytes were JSON but not a {} artifact; skipping part indexing", ARTIFACT_FORMAT);
            return List.of();
        }

        JsonNode rootIdsNode = root.get("rootIds");
        JsonNode nodesNode = root.get("nodes");
        if (rootIdsNode == null || !rootIdsNode.isArray() || nodesNode == null || !nodesNode.isObject()) {
            return List.of();
        }

        List<ParsedPart> result = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        int[] sortCounter = { 0 };
        for (JsonNode idNode : rootIdsNode) {
            walk(idNode.asText(), nodesNode, visited, result, sortCounter, 0);
        }
        return result;
    }

    // Depth cap and the visited set both guard against a hand-edited
    // artifact whose `children` form a cycle -- this JSON crosses a trust
    // boundary even though it's normally admin-authored.
    private void walk(String nodeId, JsonNode nodesNode, Set<String> visited, List<ParsedPart> result,
            int[] sortCounter, int depth) {
        if (nodeId == null || visited.contains(nodeId) || depth > MAX_DEPTH || result.size() >= MAX_PARTS) {
            return;
        }
        visited.add(nodeId);

        JsonNode node = nodesNode.get(nodeId);
        if (node == null || !node.isObject()) {
            return;
        }

        String type = node.path("type").asText(null);
        JsonNode properties = node.get("properties");
        if ("group".equals(type) && properties != null) {
            boolean isPart = properties.path("isPart").asBoolean(false);
            String name = properties.path("name").asText(null);
            if (isPart && name != null && !name.isBlank()) {
                String slug = IconKeyCodec.slugify(name);
                if (slug != null) {
                    result.add(new ParsedPart(nodeId, name, slug, sortCounter[0]++));
                }
            }
        }

        JsonNode children = node.get("children");
        if (children != null && children.isArray()) {
            for (JsonNode childId : children) {
                if (result.size() >= MAX_PARTS) return;
                walk(childId.asText(), nodesNode, visited, result, sortCounter, depth + 1);
            }
        }
    }
}
