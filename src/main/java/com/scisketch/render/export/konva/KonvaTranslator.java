package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.scisketch.render.export.konva.Js.*;
import static com.scisketch.render.export.konva.ShapeTranslator.node;
import static com.scisketch.render.export.konva.ShapeTranslator.nodeWith;

/**
 * Turns a saved sketch (a document of slides, each with a scene graph) into the payload of the platform's lean renderer:
 * plain Konva JSON per slide, which the lean page draws with Konva alone. This replaces opening the editor's own page in
 * headless Chromium (see LEAN_EXPORT_PLAN.md).
 *
 * <p>Payload: {@code { lean: 1, slides: [{ id, title, mode, width, height, colour, stage, defs }] }}. {@code stage} is the Konva
 * JSON of the whole slide; {@code defs} maps each scene-graph node id to its type, which the lint measurement needs to tell
 * scene objects from helpers.</p>
 *
 * <p>The editor stays the reference for what a slide looks like: {@link ShapeTranslator} is a port of its renderer, and the
 * parity harness in scisketch-platform ({@code tools/lean}) compares both pixel for pixel on real sketches.</p>
 */
public final class KonvaTranslator {

    /** Thrown for something the translator cannot reproduce exactly. There is no fallback renderer, so this fails the export. */
    public static final class UnsupportedForExportException extends RuntimeException {
        public UnsupportedForExportException(String message) {
            super(message);
        }
    }

    private final Set<String> warnings = new LinkedHashSet<>();

    /** Notes about things drawn as nothing (the editor draws nothing for them either), for logging. */
    public Set<String> warnings() {
        return warnings;
    }

    /** The lean payload for a whole document, a single slide, or a poster, whichever {@code document} is. */
    public ObjectNode translate(JsonNode document) {
        return translate(document, null);
    }

    /**
     * Like {@link #translate(JsonNode)} but only for the slides with these ids (null or empty: all of them), which keeps the payload small
     * when one slide of a deck is wanted. A document with exactly one real slide is always translated, whatever id was asked for: the
     * id a client holds and the id the last save has can legitimately differ (the old export page did the same).
     */
    public ObjectNode translate(JsonNode document, java.util.Collection<String> onlySlideIds) {
        ArrayNode slides = F.arrayNode();
        List<JsonNode> all = slidesOf(document);
        boolean filter = onlySlideIds != null && !onlySlideIds.isEmpty();
        List<JsonNode> wanted = new ArrayList<>();
        if (filter) {
            for (int i = 0; i < all.size(); i++) {
                String id = or(get(all.get(i), "id"), "slide-" + i).asText();
                if (onlySlideIds.contains(id)) wanted.add(all.get(i));
            }
            if (wanted.isEmpty() && all.size() == 1) wanted.addAll(all);
        } else {
            wanted.addAll(all);
        }
        int i = 0;
        for (JsonNode slide : wanted) {
            slides.add(translateSlide(slide, "slide-" + (filter ? all.indexOf(slide) : i)));
            i++;
        }
        ObjectNode payload = obj();
        payload.put("lean", 1);
        payload.set("slides", slides);
        return payload;
    }

    /** The slides inside a saved document, in the shapes the editor's export page also accepts. */
    static List<JsonNode> slidesOf(JsonNode document) {
        List<JsonNode> out = new ArrayList<>();
        JsonNode source = document;
        // a wrapped document: { sceneGraph: { layers|slides|nodes ... } }
        if (document.has("sceneGraph") && document.get("sceneGraph").isObject()
                && !document.get("sceneGraph").has("nodes") && !document.has("layers") && !document.has("slides")) {
            source = document.get("sceneGraph");
        }
        if (source.path("slides").isArray()) source.get("slides").forEach(out::add);
        else if (source.path("layers").isArray()) source.get("layers").forEach(out::add);
        else if (source.path("sceneGraph").has("nodes")) out.add(source);
        else if (source.has("nodes")) {
            ObjectNode wrapped = obj();
            wrapped.set("sceneGraph", source);
            out.add(wrapped);
        } else if (source.isObject()) {
            // A sketch with no content yet (an empty or metadata-only document): one blank slide of its size and colour, as the old export page drew
            JsonNode base = document.path("sceneGraph").isObject() ? document.get("sceneGraph") : document;
            ObjectNode blank = ((ObjectNode) base).deepCopy();
            ObjectNode rootNode = obj();
            rootNode.put("id", "root");
            rootNode.put("type", "root");
            rootNode.putNull("parent");
            rootNode.putArray("children");
            ObjectNode graph = obj();
            graph.put("root", "root");
            graph.putObject("nodes").set("root", rootNode);
            blank.set("sceneGraph", graph);
            out.add(blank);
        } else {
            throw new UnsupportedForExportException("Unsupported sketch format: expected a document of slides, a poster, or a scene graph with nodes.");
        }
        return out;
    }

    /** Translates one slide (or poster) into its lean slide entry. */
    public ObjectNode translateSlide(JsonNode slide, String fallbackId) {
        JsonNode sg = get(slide, "sceneGraph");
        JsonNode nodes = get(sg, "nodes");
        if (!nodes.isObject()) {
            throw new UnsupportedForExportException("Invalid sceneGraph in slide " + or(get(slide, "id"), fallbackId).asText() + ".");
        }
        String root = get(sg, "root").asText(null);
        if (root == null || root.isEmpty()) {
            root = "root";
            var it = nodes.fields();
            while (it.hasNext()) {
                var e = it.next();
                if ("root".equals(get(e.getValue(), "type").asText(null))) {
                    root = e.getKey();
                    break;
                }
            }
        }
        if (!nodes.has(root)) {
            throw new UnsupportedForExportException("Invalid sceneGraph in slide " + or(get(slide, "id"), fallbackId).asText() + ": missing root node \"" + root + "\".");
        }

        String id = or(get(slide, "id"), fallbackId).asText();
        double width = d(or(get(slide, "width"), 1920));
        double height = d(or(get(slide, "height"), 1080));
        JsonNode colour = or(get(slide, "colour"), "#ffffff");
        boolean poster = truthy(get(slide, "mode")) ? "poster".equals(get(slide, "mode").asText()) : truthy(get(slide, "layoutState"));

        ObjectNode out = obj();
        out.put("id", id);
        out.set("title", or(get(slide, "title"), "Export"));
        out.put("mode", poster ? "poster" : "illustration");
        set(out, "width", width);
        set(out, "height", height);
        out.set("colour", colour);

        ObjectNode stage;
        if (poster) {
            stage = PosterTranslator.stage(slide, nodes, root, width, height, colour);
        } else {
            stage = illustrationStage(id, width, height, colour, nodes, root);
        }
        out.set("stage", stage);

        ObjectNode defs = obj();
        nodes.fields().forEachRemaining(e -> {
            ObjectNode def = obj();
            def.set("type", get(e.getValue(), "type"));
            JsonNode subType = get(e.getValue(), "subType");
            if (!isUndefined(subType)) def.set("subType", subType);
            defs.set(e.getKey(), def);
        });
        out.set("defs", defs);
        return out;
    }

    // ── illustration ────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private ObjectNode illustrationStage(String slideId, double width, double height, JsonNode colour, JsonNode nodes, String root) {
        ObjectNode stageAttrs = obj();
        set(stageAttrs, "width", width);
        set(stageAttrs, "height", height);

        ObjectNode bg = obj();
        set(bg, "x", 0);
        set(bg, "y", 0);
        set(bg, "width", width);
        set(bg, "height", height);
        bg.set("fill", colour);
        bg.put("name", "canvas-background");
        bg.put("listening", false);

        List<JsonNode> scene = new ArrayList<>();
        JsonNode rootNode = nodes.get(root);
        for (JsonNode childId : get(rootNode, "children")) {
            JsonNode built = build(nodes, childId.asText(), false, null);
            if (built != null) scene.add(built);
        }

        ObjectNode backgroundLayer = obj();
        backgroundLayer.put("listening", false);
        ObjectNode sceneLayer = obj();
        sceneLayer.put("listening", false);
        return nodeWith("Stage", stageAttrs, List.<JsonNode>of(
                node("Layer", backgroundLayer, node("Rect", bg)),
                nodeWith("Layer", sceneLayer, scene)));
    }

    /** sceneGraphToRenderTree + RenderGroup/RenderShape in one walk. {@code parentGroupId} is null at the top level. */
    private JsonNode build(JsonNode nodes, String nodeId, boolean inheritedLocked, String parentGroupId) {
        JsonNode sceneNode = nodes.get(nodeId);
        if (sceneNode == null) return null;
        boolean effectiveLocked = inheritedLocked || truthy(get(sceneNode, "properties", "locked"));
        String type = get(sceneNode, "type").asText("");

        if (type.equals("group")) {
            JsonNode t = get(sceneNode, "transform");
            JsonNode props = get(sceneNode, "properties");
            ObjectNode a = obj();
            a.put("id", nodeId);
            a.put("name", "selectable");
            set(a, "x", or(get(t, "x"), 0));
            set(a, "y", or(get(t, "y"), 0));
            set(a, "rotation", or(get(t, "rotation"), 0));
            set(a, "scaleX", or(get(t, "scaleX"), 1));
            set(a, "scaleY", or(get(t, "scaleY"), 1));
            a.put("visible", !(props.has("visible") && props.get("visible").isBoolean() && !props.get("visible").booleanValue()));
            set(a, "opacity", nullish(get(props, "opacity"), 1));
            // a group nested in another group is not draggable (irrelevant to a render, kept for the structure's sake)
            a.put("draggable", !effectiveLocked && parentGroupId == null);
            List<JsonNode> children = new ArrayList<>();
            for (JsonNode childId : get(sceneNode, "children")) {
                JsonNode built = build(nodes, childId.asText(), effectiveLocked, nodeId);
                if (built != null) children.add(built);
            }
            return nodeWith("Group", a, children);
        }
        if (type.equals("root")) return null;

        ObjectNode shape = ShapeTranslator.flatten(sceneNode, effectiveLocked);
        ObjectNode common = ShapeTranslator.commonProps(shape, parentGroupId != null);
        JsonNode rendered = ShapeTranslator.render(shape, common);
        if (rendered == null) warnings.add("nothing drawn for node type '" + type + "'");
        return rendered;
    }
}
