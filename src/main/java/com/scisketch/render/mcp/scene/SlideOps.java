package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.McpToolException;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Slide-level operations on an illustration document ({@code layers: [slide, ...]}), the same ones the editor's slide panel and canvas
 * settings offer (move, remove, background colour, canvas size) plus duplicate. Pure functions over the parsed document, validated and
 * bounded; the caller saves through the editor's normal save.
 *
 * <p>What the editor persists, and therefore what is real here: each slide's {@code title}, {@code colour} and {@code sceneGraph}; the
 * slide order is the array order ({@code order} is re-derived on load); the canvas size is document-wide ({@code width}/{@code height}
 * are re-read from the document root for every slide on load). Which slide is "active" is not persisted (a sketch always opens on its
 * first slide), so there is nothing to set for it.</p>
 */
public final class SlideOps {
    public static final int MIN_SIDE = 90;   // the canvas bar's own minimum
    public static final int MAX_SIDE = 10_000;
    public static final long MAX_PIXELS = 50_000_000L;
    public static final List<String> DIRECTIONS = List.of("up", "down", "beginning", "end");
    /**
     * Which point of the old canvas existing content stays attached to when the canvas changes size: the editor's nine handles. top-left
     * moves nothing (the canvas grows right and down); bottom-right moves content by the whole change (the canvas grows up and left).
     */
    public static final List<String> KEEP = List.of("top-left", "top-center", "top-right", "middle-left", "center", "middle-right",
            "bottom-left", "bottom-center", "bottom-right");
    public static final List<String> UNITS = List.of("px", "in", "cm");
    /** The aspect-ratio presets of the canvas bar (ASPECT_PRESETS in CanvasSettings.jsx), as width / height. */
    public static final Map<String, Double> ASPECTS = aspects();
    /** The editor's canvas presets (CanvasSettings.jsx CANVAS_PRESETS), label -> {width, height}. */
    public static final Map<String, int[]> PRESETS = presets();

    private static final SecureRandom RANDOM = new SecureRandom();

    private SlideOps() {
    }

    private static Map<String, int[]> presets() {
        Map<String, int[]> m = new LinkedHashMap<>();
        m.put("1-Column Figure", new int[] {340, 340});
        m.put("2-Column Figure", new int[] {680, 500});
        m.put("A4 Document", new int[] {794, 1123});
        m.put("Instagram Square", new int[] {1080, 1080});
        m.put("Presentation 16:9", new int[] {1920, 1080});
        m.put("Presentation 4:3", new int[] {1024, 768});
        m.put("Twitter/X Post", new int[] {1200, 675});
        m.put("US Letter", new int[] {816, 1056});
        m.put("Default", new int[] {960, 672});   // the bar's Reset button
        return m;
    }

    private static Map<String, Double> aspects() {
        Map<String, Double> m = new LinkedHashMap<>();
        m.put("16:9", 16.0 / 9);
        m.put("10:7", 10.0 / 7);
        m.put("4:3", 4.0 / 3);
        m.put("1:1", 1.0);
        m.put("2:3", 2.0 / 3);
        return m;
    }

    /** 96 px per inch, as the editor does (toPx in CanvasSettings.jsx). */
    public static double toPx(double value, String unit) {
        return switch (unit) {
            case "in" -> value * 96;
            case "cm" -> value * 96 / 2.54;
            default -> value;
        };
    }

    public record Size(int width, int height) {
    }

    /**
     * Works out the canvas size from what the canvas bar offers: a preset, OR width and height in a unit, OR an aspect-ratio preset with
     * one side (or with neither, the current width, as picking a ratio in the bar does).
     */
    public static Size resolveSize(Double width, Double height, String unit, String aspectRatio, String preset, int currentWidth) {
        if (preset != null) {
            if (width != null || height != null || aspectRatio != null) throw new McpToolException("Give a `preset` OR `width`/`height` (optionally with an aspectRatio), not both.");
            int[] p = PRESETS.get(preset);
            if (p == null) throw new McpToolException("Unknown preset. Choose one of: " + String.join(", ", PRESETS.keySet()) + ".");
            return new Size(p[0], p[1]);
        }
        String u = unit == null ? "px" : unit;
        if (!UNITS.contains(u)) throw new McpToolException("`unit` must be one of " + UNITS + ".");
        double w;
        double h;
        if (aspectRatio != null) {
            Double r = ASPECTS.get(aspectRatio);
            if (r == null) throw new McpToolException("`aspectRatio` must be one of " + ASPECTS.keySet() + ".");
            if (width != null && height != null) throw new McpToolException("With an aspectRatio give only one of `width` or `height`; the other follows from the ratio.");
            if (height != null) {
                h = toPx(height, u);
                w = h * r;
            } else {
                w = width != null ? toPx(width, u) : currentWidth;
                h = w / r;
            }
        } else {
            if (width == null || height == null) throw new McpToolException("Give both `width` and `height`, a `preset`, or an `aspectRatio` with one side.");
            w = toPx(width, u);
            h = toPx(height, u);
        }
        return new Size((int) Math.round(w), (int) Math.round(h));
    }

    // ---- lookup -------------------------------------------------------------------------------------------

    private static ArrayNode layers(ObjectNode doc) {
        JsonNode l = doc.get("layers");
        if (l == null || !l.isArray() || l.isEmpty()) throw new McpToolException("This illustration has no slides yet. Add one with add_slide.");
        return (ArrayNode) l;
    }

    public static int indexOf(ObjectNode doc, String slideId) {
        ArrayNode layers = layers(doc);
        for (int i = 0; i < layers.size(); i++) if (slideId.equals(layers.get(i).path("id").asText())) return i;
        throw new McpToolException("Slide not found: " + slideId + ". Use get_sketch_outline to see the slide ids.");
    }

    /** Re-derives each slide's {@code order} from its place in the list, as the editor does after every change. */
    public static void normalizeOrder(ObjectNode doc) {
        ArrayNode layers = layers(doc);
        for (int i = 0; i < layers.size(); i++) if (layers.get(i) instanceof ObjectNode s) s.put("order", i);
    }

    /** The slides in order, as short rows for the tool result. */
    public static List<Map<String, Object>> overview(ObjectNode doc) {
        List<Map<String, Object>> out = new ArrayList<>();
        ArrayNode layers = layers(doc);
        for (int i = 0; i < layers.size(); i++) {
            JsonNode s = layers.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("position", i + 1);
            m.put("slideId", s.path("id").asText());
            m.put("title", clip(s.path("title").asText(""), 80));
            out.add(m);
        }
        return out;
    }

    // ---- move -----------------------------------------------------------------------------------------------

    /** Moves a slide to a 1-based {@code position}, or one step up/down, or to the beginning/end. Exactly one of the two is given. */
    public static int move(ObjectNode doc, String slideId, Integer position, String direction) {
        if ((position == null) == (direction == null)) throw new McpToolException("Give exactly one of `position` (the new slide number) or `direction`.");
        ArrayNode layers = layers(doc);
        int from = indexOf(doc, slideId);
        int to;
        if (position != null) {
            if (position < 1 || position > layers.size()) throw new McpToolException("`position` must be between 1 and " + layers.size() + " (the number of slides).");
            to = position - 1;
        } else {
            to = switch (direction) {
                case "up" -> from - 1;
                case "down" -> from + 1;
                case "beginning" -> 0;
                case "end" -> layers.size() - 1;
                default -> throw new McpToolException("`direction` must be one of " + DIRECTIONS + ".");
            };
            if (to < 0) throw new McpToolException("That slide is already first.");
            if (to >= layers.size()) throw new McpToolException("That slide is already last.");
        }
        if (to == from) throw new McpToolException("That slide is already at position " + (to + 1) + ".");
        JsonNode moved = layers.remove(from);
        layers.insert(to, moved);
        normalizeOrder(doc);
        return to + 1;
    }

    // ---- remove ----------------------------------------------------------------------------------------------

    /** Removes a slide and everything on it. The last slide can't be removed (as in the editor); the title must be given exactly. */
    public static String remove(ObjectNode doc, String slideId, String confirmTitle) {
        ArrayNode layers = layers(doc);
        if (layers.size() <= 1) throw new McpToolException("The only slide of an illustration can't be removed; add another first, or delete the whole sketch.");
        int i = indexOf(doc, slideId);
        String title = layers.get(i).path("title").asText("");
        if (!title.equals(confirmTitle)) {
            throw new McpToolException("confirmTitle must be this slide's exact title (\"" + clip(title, 80) + "\"). Nothing was removed.");
        }
        layers.remove(i);
        normalizeOrder(doc);
        return title;
    }

    // ---- duplicate -----------------------------------------------------------------------------------------

    /**
     * Copies a slide with all its objects under fresh ids, right after the original (or at {@code position}). Not an editor feature: it is
     * what building a deck from a template slide needs. Returns the new slide's id.
     */
    public static String duplicate(ObjectNode doc, String slideId, String title, Integer position) {
        ArrayNode layers = layers(doc);
        if (layers.size() >= SceneOps.MAX_SLIDES) throw new McpToolException("A sketch can have at most " + SceneOps.MAX_SLIDES + " slides.");
        int from = indexOf(doc, slideId);
        int to = position == null ? from + 1 : position - 1;
        if (to < 0 || to > layers.size()) throw new McpToolException("`position` must be between 1 and " + (layers.size() + 1) + ".");

        ObjectNode copy = layers.get(from).deepCopy();
        String newId = "slide-" + System.currentTimeMillis() + "-" + suffix(9);
        copy.put("id", newId);
        copy.put("title", title != null ? title : clip(copy.path("title").asText("Slide"), 100) + " (copy)");
        copy.put("active", false);

        JsonNode sg = copy.get("sceneGraph");
        if (sg instanceof ObjectNode graph && graph.get("nodes") instanceof ObjectNode nodes) {
            Map<String, String> ids = new HashMap<>();
            ids.put(graph.path("root").asText(""), newId + "-root");
            Iterator<String> names = nodes.fieldNames();
            while (names.hasNext()) {
                String old = names.next();
                ids.putIfAbsent(old, old.equals(graph.path("root").asText()) ? newId + "-root" : freshId(old));
            }
            ObjectNode renamed = nodes.objectNode();
            nodes.fields().forEachRemaining(e -> {
                ObjectNode n = (ObjectNode) e.getValue();
                String id = ids.get(e.getKey());
                n.put("id", id);
                if (n.hasNonNull("parent")) n.put("parent", ids.getOrDefault(n.get("parent").asText(), n.get("parent").asText()));
                if (n.get("children") instanceof ArrayNode kids) {
                    for (int k = 0; k < kids.size(); k++) kids.set(k, kids.get(k).isTextual() ? kids.textNode(ids.getOrDefault(kids.get(k).asText(), kids.get(k).asText())) : kids.get(k));
                }
                renamed.set(id, n);
            });
            graph.set("nodes", renamed);
            graph.put("root", ids.get(graph.path("root").asText()));
        }
        layers.insert(to, copy);
        normalizeOrder(doc);
        return newId;
    }

    /** A new id in the same style as the old one ({@code type-<millis>-<random>}), so lists stay readable. */
    private static String freshId(String old) {
        int dash = old.indexOf('-');
        String prefix = dash > 0 ? old.substring(0, dash) : "node";
        return prefix + "-" + System.currentTimeMillis() + "-" + suffix(8);
    }

    // ---- background and size -----------------------------------------------------------------------------

    /**
     * Sets a slide's background colour (every slide with {@code all}), and the document's default colour that new slides start with,
     * exactly like the editor's CHANGE_SLIDE_COLOUR. Returns how many slides changed.
     */
    public static int setBackground(ObjectNode doc, String slideId, String colour, boolean all) {
        ArrayNode layers = layers(doc);
        int changed = 0;
        if (all) {
            for (JsonNode s : layers) {
                ((ObjectNode) s).put("colour", colour);
                changed++;
            }
        } else {
            ((ObjectNode) layers.get(indexOf(doc, slideId))).put("colour", colour);
            changed = 1;
        }
        doc.put("colour", colour);
        return changed;
    }

    /**
     * Sets the canvas size of every slide (and the sketch's own size), or only of {@code slideId} (the canvas bar with "Apply to All Slides" off;
     * a slide with its own size keeps it on reload). Existing objects are shifted so the content stays attached to the {@code keep} point of the
     * old canvas; content that no longer fits is not removed, it just lies outside the canvas. Objects are not scaled.
     */
    public static void resize(ObjectNode doc, String slideId, int width, int height, String keep) {
        if (width < MIN_SIDE || height < MIN_SIDE || width > MAX_SIDE || height > MAX_SIDE) {
            throw new McpToolException("Width and height must each be between " + MIN_SIDE + " and " + MAX_SIDE + " px (that is " + width + " x " + height + ").");
        }
        if ((long) width * height > MAX_PIXELS) throw new McpToolException("That canvas has too many pixels (limit 50 million).");
        if (!KEEP.contains(keep)) throw new McpToolException("`keepContent` must be one of " + KEEP + ".");
        double fx = keep.endsWith("left") ? 0.0 : keep.endsWith("right") ? 1.0 : 0.5;
        double fy = keep.startsWith("top") ? 0.0 : keep.startsWith("bottom") ? 1.0 : 0.5;
        ArrayNode layers = layers(doc);
        int target = slideId == null ? -1 : indexOf(doc, slideId);
        for (int i = 0; i < layers.size(); i++) {
            if (target >= 0 && i != target) continue;
            ObjectNode slide = (ObjectNode) layers.get(i);
            double dx = (width - slide.path("width").asDouble(doc.path("width").asDouble(960))) * fx;
            double dy = (height - slide.path("height").asDouble(doc.path("height").asDouble(672))) * fy;
            if (dx != 0 || dy != 0) shiftContent(slide.path("sceneGraph"), dx, dy);
            slide.put("width", width);
            slide.put("height", height);
        }
        if (target < 0) {
            doc.put("width", width);
            doc.put("height", height);
        }
    }

    /** Moves every top-level object of a slide. Every node type is positioned by its transform (lines too, in this app's own convention). */
    private static void shiftContent(JsonNode sceneGraph, double dx, double dy) {
        String rootId = sceneGraph.path("root").asText("");
        JsonNode nodes = sceneGraph.path("nodes");
        for (JsonNode childId : nodes.path(rootId).path("children")) {
            JsonNode n = nodes.get(childId.asText());
            if (n == null || !(n.path("transform") instanceof ObjectNode t)) continue;
            t.put("x", t.path("x").asDouble(0) + dx);
            t.put("y", t.path("y").asDouble(0) + dy);
        }
    }

    // ---- helpers -----------------------------------------------------------------------------------------------

    private static String suffix(int n) {
        String alphabet = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        return sb.toString();
    }

    private static String clip(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }
}
