package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.McpToolException;
import com.scisketch.render.mcp.ToolArg;
import com.scisketch.render.mcp.ToolArgs;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure, validated edits to a saved scene-graph document -- no database, no HTTP. This is the ONLY place
 * MCP tools are allowed to touch scene-graph JSON, so the rules live in one spot:
 * <ul>
 *   <li>only a curated set of shape kinds can be created, each mirroring the palette's {@code config}
 *       in {@code scisketch-client/src/data/shapesAndLines.jsx} (see {@code ShapeGuide.md});</li>
 *   <li>every number, colour and string is range/format checked ({@link ToolArg});</li>
 *   <li>locked nodes are never touched; the structural {@code root} node is never removed;</li>
 *   <li>posters are layout-managed, so only text styling of existing nodes may change there.</li>
 * </ul>
 * Saved formats (verified on real data): illustration {@code {layers:[{id,title,sceneGraph:{root,nodes}}]}},
 * poster {@code {sceneGraph:{root,nodes},layoutState,...}}; {@code nodes} is an object keyed by node id.
 */
public final class SceneOps {
    public static final int MAX_NODES_PER_GRAPH = 3000;
    public static final int MAX_SLIDES = 50;
    public static final int MAX_BATCH = 25;

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern FONT = Pattern.compile("^[A-Za-z0-9 ,'_-]{1,60}$");

    private static final String DEFAULT_FILL = "#CBD5E1";   // shapes.templateFill
    private static final String DEFAULT_STROKE = "#475569"; // shapes.templateStroke

    private SceneOps() {
    }

    // ---- argument declarations (shared by the tools and the validation below) -------------------

    public static final List<String> SHAPE_KINDS = List.of("rect", "rounded_rect", "circle", "ellipse", "triangle",
            "diamond", "star", "pentagon", "hexagon", "text", "line", "arrow");

    /** One element of {@code add_shapes.shapes}. */
    public static final List<ToolArg> SHAPE_ITEM = List.of(
            ToolArg.requiredEnum("kind", "What to draw", SHAPE_KINDS.toArray(String[]::new)),
            ToolArg.number("x", "Left edge (for line/arrow: start x), in slide pixels", -5000, 20000, true),
            ToolArg.number("y", "Top edge (for line/arrow: start y), in slide pixels", -5000, 20000, true),
            ToolArg.number("width", "Width in pixels (shapes; text box width, default 200)", 1, 5000, false),
            ToolArg.number("height", "Height in pixels (shapes)", 1, 5000, false),
            ToolArg.number("x2", "Line/arrow end x", -5000, 20000, false),
            ToolArg.number("y2", "Line/arrow end y", -5000, 20000, false),
            ToolArg.text("text", "Text content (kind=text), up to 2000 characters", 2000),
            ToolArg.number("fontSize", "Font size 6-400 (default 16)", 6, 400, false),
            ToolArg.string("fontFamily", "Font family, e.g. Arial", 60),
            ToolArg.enumOf("fontStyle", "Text style", null, "normal", "bold", "italic", "bold italic"),
            ToolArg.enumOf("align", "Text alignment", null, "left", "center", "right"),
            ToolArg.color("fill", "Fill colour #RRGGBB (#RRGGBB00 = transparent); text colour for kind=text"),
            ToolArg.color("stroke", "Outline / line colour #RRGGBB"),
            ToolArg.number("strokeWidth", "Outline / line width 0-100", 0, 100, false),
            ToolArg.number("cornerRadius", "Corner radius for rect/rounded_rect", 0, 2500, false),
            ToolArg.number("rotation", "Degrees, -360 to 360", -360, 360, false),
            ToolArg.number("opacity", "0 (invisible) to 1", 0, 1, false),
            ToolArg.enumOf("arrowStart", "Line/arrow start cap", null, "none", "arrow"),
            ToolArg.enumOf("arrowEnd", "Line/arrow end cap", null, "none", "arrow"));

    /** One element of {@code update_nodes.updates}. */
    public static final List<ToolArg> UPDATE_ITEM = List.of(
            ToolArg.id("nodeId", "The node to change (from list_nodes)", true),
            ToolArg.number("x", "New left edge (lines/arrows: start x; the whole line moves)", -5000, 20000, false),
            ToolArg.number("y", "New top edge (lines/arrows: start y; the whole line moves)", -5000, 20000, false),
            ToolArg.number("x2", "Lines/arrows only: new end x", -5000, 20000, false),
            ToolArg.number("y2", "Lines/arrows only: new end y", -5000, 20000, false),
            ToolArg.number("width", "New width", 1, 5000, false),
            ToolArg.number("height", "New height", 1, 5000, false),
            ToolArg.text("text", "New text content (text nodes)", 2000),
            ToolArg.number("fontSize", "Font size 6-400", 6, 400, false),
            ToolArg.string("fontFamily", "Font family", 60),
            ToolArg.enumOf("fontStyle", "Text style (posters: normal, bold, italic and bold italic are all available)", null, "normal", "bold", "italic", "bold italic"),
            ToolArg.enumOf("align", "Text alignment (justify is for poster text only)", null, "left", "center", "right", "justify"),
            ToolArg.number("lineHeight", "Posters only: line spacing multiplier, 0.8-3 (the editor offers 1, 1.15, 1.5 and 2)", 0.8, 3, false),
            ToolArg.enumOf("verticalAlign", "Posters only: where the text sits in its box", null, "top", "middle", "bottom"),
            ToolArg.enumOf("listStyle", "Posters only: a real bulleted or numbered list, or none", null, "none", "bullet", "ordered"),
            ToolArg.enumOf("textDecoration", "Posters only: underline or none", null, "none", "underline"),
            ToolArg.color("fill", "Fill / text colour"),
            ToolArg.color("stroke", "Outline / line colour"),
            ToolArg.number("strokeWidth", "Outline width 0-100", 0, 100, false),
            ToolArg.number("cornerRadius", "Corner radius", 0, 2500, false),
            ToolArg.number("rotation", "Degrees", -360, 360, false),
            ToolArg.number("opacity", "0 to 1", 0, 1, false));

    /** The fields a poster node may change: its layout (position/size) belongs to the poster layout engine. */
    private static final Set<String> POSTER_EDITABLE = Set.of("text", "fontSize", "fontFamily", "fontStyle", "align", "fill",
            "lineHeight", "verticalAlign", "listStyle", "textDecoration");
    /** Update fields that only exist on poster text; an illustration would silently ignore them, so they are refused there. */
    private static final Set<String> POSTER_ONLY = Set.of("lineHeight", "verticalAlign", "listStyle", "textDecoration");
    /** The fonts the poster editor's Font menu offers (TextSettings.jsx FONT_FAMILIES); anything else would not be loaded by the renderer. */
    public static final List<String> POSTER_FONTS = List.of("Roboto", "Inter", "Outfit", "Helvetica");

    // ---- locating the graph to edit --------------------------------------------------------------

    public static boolean isPoster(int sketchType) {
        return sketchType == 3;
    }

    /** Makes sure an (initially empty) illustration document has at least one slide, as the editor would on first load. */
    public static void bootstrapIllustration(ObjectNode doc) {
        JsonNode layers = doc.get("layers");
        if (layers != null && layers.isArray() && layers.size() > 0) return;
        if (!doc.has("version")) doc.put("version", "2.0");
        if (!doc.has("colour")) doc.put("colour", "#FFFFFF");
        if (!doc.has("width")) doc.put("width", 960);
        if (!doc.has("height")) doc.put("height", 672);
        ArrayNode arr = doc.putArray("layers");
        arr.add(newSlide(0, "Slide 1", true, doc.path("colour").asText("#FFFFFF"), doc.path("width").asInt(960), doc.path("height").asInt(672)));
    }

    /** The scene graph ({@code {root, nodes}}) an edit applies to: the poster's single graph, or a slide's (default: first). */
    public static ObjectNode graphFor(ObjectNode doc, boolean poster, String slideId) {
        if (poster) {
            JsonNode sg = doc.get("sceneGraph");
            if (sg == null || !sg.isObject() || !sg.path("nodes").isObject()) {
                throw new McpToolException("This poster has no content yet. Build its layout with add_poster_section (add the title banner last), then add_poster_text / add_poster_image.");
            }
            return (ObjectNode) sg;
        }
        JsonNode layers = doc.get("layers");
        if (layers == null || !layers.isArray() || layers.isEmpty()) {
            throw new McpToolException("This illustration has no slides.");
        }
        for (JsonNode layer : layers) {
            if (slideId == null || slideId.equals(layer.path("id").asText())) {
                JsonNode sg = layer.get("sceneGraph");
                if (sg != null && sg.isObject() && sg.path("nodes").isObject()) return (ObjectNode) sg;
                if (layer instanceof ObjectNode l) return ensureSceneGraph(l);
            }
        }
        throw new McpToolException("Slide not found: " + slideId + ". Use get_sketch_outline to see slide ids.");
    }

    private static ObjectNode ensureSceneGraph(ObjectNode layer) {
        String rootId = layer.path("id").asText("slide") + "-root";
        ObjectNode sg = layer.putObject("sceneGraph");
        sg.put("root", rootId);
        sg.putObject("nodes").set(rootId, rootNode(rootId));
        return sg;
    }

    // ---- slides -------------------------------------------------------------------------------------

    public static String addSlide(ObjectNode doc, String title) {
        ArrayNode layers = doc.withArrayProperty("layers");
        if (layers.size() >= MAX_SLIDES) throw new McpToolException("A sketch can have at most " + MAX_SLIDES + " slides.");
        JsonNode ref = layers.isEmpty() ? doc : layers.get(0);
        ObjectNode slide = newSlide(layers.size(), title, false,
                ref.path("colour").asText(doc.path("colour").asText("#FFFFFF")),
                ref.path("width").asInt(doc.path("width").asInt(960)),
                ref.path("height").asInt(doc.path("height").asInt(672)));
        layers.add(slide);
        return slide.get("id").asText();
    }

    public static void renameSlide(ObjectNode doc, String slideId, String title) {
        for (JsonNode layer : doc.path("layers")) {
            if (slideId.equals(layer.path("id").asText()) && layer instanceof ObjectNode l) {
                l.put("title", title);
                return;
            }
        }
        throw new McpToolException("Slide not found: " + slideId + ".");
    }

    private static ObjectNode newSlide(int order, String title, boolean active, String colour, int width, int height) {
        String id = "slide-" + System.currentTimeMillis() + "-" + randomSuffix(9);
        String rootId = id + "-root";
        ObjectNode slide = F.objectNode();
        slide.put("id", id);
        slide.put("order", order);
        slide.put("title", title);
        slide.put("active", active);
        slide.put("colour", colour);
        slide.put("width", width);
        slide.put("height", height);
        ObjectNode sg = slide.putObject("sceneGraph");
        sg.put("root", rootId);
        sg.putObject("nodes").set(rootId, rootNode(rootId));
        return slide;
    }

    private static ObjectNode rootNode(String rootId) {
        ObjectNode n = F.objectNode();
        n.put("id", rootId);
        n.put("type", "root");
        n.putNull("parent");
        n.putArray("children");
        n.set("transform", transform(0, 0, 0));
        n.putObject("properties");
        n.putObject("metadata").put("createdAt", now()).put("modifiedAt", now());
        return n;
    }

    // ---- adding shapes --------------------------------------------------------------------------------

    /** Adds one shape/text/line to {@code graph}; returns the new node id. */
    public static String addShape(ObjectNode graph, ToolArgs a) {
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        if (nodes.size() >= MAX_NODES_PER_GRAPH) {
            throw new McpToolException("This slide already has " + MAX_NODES_PER_GRAPH + " objects; add a new slide instead.");
        }
        String rootId = graph.path("root").asText();
        JsonNode root = nodes.get(rootId);
        if (root == null || !root.isObject()) throw new McpToolException("This slide's scene graph is damaged (no root).");

        String kind = a.str("kind");
        double x = a.number("x");
        double y = a.number("y");
        double rotation = orZero(a.number("rotation"));
        ObjectNode props = F.objectNode();
        String type;
        double nodeX = x;
        double nodeY = y;

        switch (kind) {
            case "text" -> {
                if (!a.has("text")) throw new McpToolException("kind=text needs 'text'.");
                type = "text";
                props.setAll(textDefaults(a));
            }
            case "line", "arrow" -> {
                if (!a.has("x2") || !a.has("y2")) throw new McpToolException("kind=" + kind + " needs 'x2' and 'y2'.");
                type = kind;
                if (a.has("rotation")) throw new McpToolException("Rotate a line by choosing its end points (x2, y2), not with 'rotation'.");
                double dx = a.number("x2") - x;
                double dy = a.number("y2") - y;
                props.putArray("points").add(0).add(0).add(dx).add(dy);
                // The editor draws a line's points at (x + p - 2*mid): with points [0,0,dx,dy] that spans
                // [x-dx, x], so the node sits at the line's END point and the start lands on (x1, y1).
                nodeX = a.number("x2");
                nodeY = a.number("y2");
                props.put("width", Math.max(Math.abs(dx), 1));
                props.put("height", Math.max(Math.abs(dy), 1));
                props.put("stroke", a.has("stroke") ? a.str("stroke") : DEFAULT_STROKE);
                props.put("strokeWidth", a.has("strokeWidth") ? a.number("strokeWidth") : 2.0);
                props.put("arrowStart", a.has("arrowStart") ? a.str("arrowStart") : "none");
                props.put("arrowEnd", a.has("arrowEnd") ? a.str("arrowEnd") : kind.equals("arrow") ? "arrow" : "none");
                props.put("lineType", "straight");
            }
            default -> {
                if (!a.has("width") || !a.has("height")) throw new McpToolException("kind=" + kind + " needs 'width' and 'height'.");
                double w = a.number("width");
                double h = a.number("height");
                props.put("width", w);
                props.put("height", h);
                props.put("fill", a.has("fill") ? a.str("fill") : DEFAULT_FILL);
                props.put("stroke", a.has("stroke") ? a.str("stroke") : DEFAULT_STROKE);
                props.put("strokeWidth", a.has("strokeWidth") ? a.number("strokeWidth") : 2.0);
                switch (kind) {
                    case "rect" -> {
                        type = "rect";
                        if (a.has("cornerRadius")) props.put("cornerRadius", a.number("cornerRadius"));
                    }
                    case "rounded_rect" -> {
                        type = "rect";
                        props.put("cornerRadius", a.has("cornerRadius") ? a.number("cornerRadius") : Math.min(w, h) * 0.25);
                    }
                    case "circle", "ellipse" -> {
                        type = "circle";
                        props.put("radius", Math.min(w, h) / 2);
                        nodeX = x + w / 2;  // circles are centred on their origin
                        nodeY = y + h / 2;
                    }
                    case "triangle", "pentagon", "hexagon" -> {
                        type = "regularPolygon";
                        props.put("sides", kind.equals("triangle") ? 3 : kind.equals("pentagon") ? 5 : 6);
                        props.put("radius", Math.min(w, h) / 2);
                        nodeX = x + w / 2;
                        nodeY = y + h / 2;
                    }
                    case "diamond" -> {
                        type = "diamond";
                        nodeX = x + w / 2;
                        nodeY = y + h / 2;
                    }
                    case "star" -> {
                        type = "star";
                        props.put("numPoints", 5);
                        props.put("outerRadius", Math.min(w, h) / 2);
                        props.put("innerRadius", Math.min(w, h) / 4);
                        nodeX = x + w / 2;
                        nodeY = y + h / 2;
                    }
                    default -> throw new McpToolException("Unknown kind: " + kind);
                }
            }
        }
        if (a.has("opacity")) props.put("opacity", a.number("opacity"));

        String id = newId(type);
        ObjectNode node = F.objectNode();
        node.put("id", id);
        node.put("type", type);
        node.put("parent", rootId);
        node.putArray("children");
        node.set("transform", transform(nodeX, nodeY, rotation));
        props.putIfAbsent("opacity", F.numberNode(1));
        props.put("visible", true);
        props.put("draggable", true);
        props.put("locked", false);
        node.set("properties", props);
        node.putObject("metadata").put("createdAt", now()).put("modifiedAt", now());

        nodes.set(id, node);
        ((ArrayNode) root.get("children")).add(id);
        return id;
    }

    /** Largest side an image is placed at when no size is given (as the editor's own image ingest does). */
    public static final double MAX_PLACED_IMAGE = 480;

    /**
     * Adds a picture ({@code type:"image"}, the shape the Uploads panel creates) at the top-left ({@code x},{@code y}).
     * {@code width}/{@code height} may be null: the image is then fitted to {@value #MAX_PLACED_IMAGE} px keeping its
     * proportions; with only one given the other follows the aspect ratio. Returns the new node id.
     */
    public static String addImage(ObjectNode graph, String url, int pxW, int pxH, Double width, Double height, double x, double y) {
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        if (nodes.size() >= MAX_NODES_PER_GRAPH) {
            throw new McpToolException("This slide already has " + MAX_NODES_PER_GRAPH + " objects; add a new slide instead.");
        }
        String rootId = graph.path("root").asText();
        JsonNode root = nodes.get(rootId);
        if (root == null || !root.isObject()) throw new McpToolException("This slide's scene graph is damaged (no root).");

        double aspect = pxW > 0 && pxH > 0 ? (double) pxW / pxH : 1.0;
        double w;
        double h;
        if (width != null && height != null) {
            w = width;
            h = height;
        } else if (width != null) {
            w = width;
            h = width / aspect;
        } else if (height != null) {
            h = height;
            w = height * aspect;
        } else {
            double natW = pxW > 0 ? pxW : MAX_PLACED_IMAGE;
            double natH = pxH > 0 ? pxH : MAX_PLACED_IMAGE;
            double scale = Math.min(1.0, MAX_PLACED_IMAGE / Math.max(natW, natH));
            w = Math.round(natW * scale);
            h = Math.round(natH * scale);
        }
        if (!(w >= 1 && h >= 1 && w <= 20_000 && h <= 20_000)) throw new McpToolException("The image size must be between 1 and 20000 px.");

        ObjectNode props = F.objectNode();
        props.put("width", w);
        props.put("height", h);
        props.put("url", url);
        props.put("opacity", 1);
        props.put("visible", true);
        props.put("draggable", true);
        props.put("locked", false);

        String id = newId("image");
        ObjectNode node = F.objectNode();
        node.put("id", id);
        node.put("type", "image");
        node.put("parent", rootId);
        node.putArray("children");
        node.set("transform", transform(x, y, 0));
        node.set("properties", props);
        node.putObject("metadata").put("createdAt", now()).put("modifiedAt", now());
        nodes.set(id, node);
        ((ArrayNode) root.get("children")).add(id);
        return id;
    }

    // ---- pen paths -----------------------------------------------------------------------------------------------------

    /** How a pen path looks. {@code fill} null means no fill (an open path is never filled by the pen), as in the editor. */
    public record PenStyle(String fill, String stroke, double strokeWidth, double opacity, Double dash) {
    }

    /**
     * Adds pen strokes the way the editor's pen tool does (CanvasArea finalizePenDrawing): one {@code path} node per stroke at the
     * stroke's top-left, anchors stored relative to it, {@code pathData} derived from them, {@code width}/{@code height} the anchors'
     * box. With {@code group} the strokes become the children of one {@code group} node so the drawing moves as one object.
     * {@code contours} are in slide coordinates. Returns the ids of the created nodes (the group's id first when grouped).
     */
    public static List<String> addPaths(ObjectNode graph, List<PenPaths.Contour> contours, List<PenStyle> styles, boolean group) {
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        int needed = contours.size() + (group ? 1 : 0);
        if (nodes.size() + needed > MAX_NODES_PER_GRAPH) {
            throw new McpToolException("This slide would exceed " + MAX_NODES_PER_GRAPH + " objects; use a new slide.");
        }
        String rootId = graph.path("root").asText();
        JsonNode root = nodes.get(rootId);
        if (root == null || !root.isObject()) throw new McpToolException("This slide's scene graph is damaged (no root).");

        double gx = 0, gy = 0, gx2 = 0, gy2 = 0;
        if (group) {
            gx = Double.MAX_VALUE;
            gy = Double.MAX_VALUE;
            gx2 = -Double.MAX_VALUE;
            gy2 = -Double.MAX_VALUE;
            for (PenPaths.Contour c : contours) {
                double[] b = c.bounds();
                gx = Math.min(gx, b[0]);
                gy = Math.min(gy, b[1]);
                gx2 = Math.max(gx2, b[2]);
                gy2 = Math.max(gy2, b[3]);
            }
        }

        List<String> ids = new ArrayList<>();
        ObjectNode groupNode = null;
        String parentId = rootId;
        if (group) {
            String gid = newId("group");
            groupNode = F.objectNode();
            groupNode.put("id", gid);
            groupNode.put("type", "group");
            groupNode.put("parent", rootId);
            groupNode.putArray("children");
            groupNode.set("transform", transform(gx, gy, 0));
            ObjectNode gp = groupNode.putObject("properties");
            gp.put("width", gx2 - gx);
            gp.put("height", gy2 - gy);
            gp.put("opacity", 1);
            gp.put("visible", true);
            gp.put("draggable", true);
            gp.put("locked", false);
            groupNode.putObject("metadata").put("createdAt", now()).put("modifiedAt", now());
            nodes.set(gid, groupNode);
            ((ArrayNode) root.get("children")).add(gid);
            ids.add(gid);
            parentId = gid;
        }

        for (int i = 0; i < contours.size(); i++) {
            PenPaths.Contour world = contours.get(i);
            PenStyle st = styles.get(i);
            double[] b = world.bounds();
            // inside a group the stroke sits relative to the group's origin; otherwise at its own top-left
            double ox = group ? gx : 0, oy = group ? gy : 0;
            PenPaths.Contour local = world.relativeTo(b[0], b[1]);

            ObjectNode props = F.objectNode();
            ArrayNode segs = props.putArray("segments");
            for (PenPaths.Anchor a : local.anchors()) {
                ObjectNode seg = segs.addObject();
                seg.put("x", a.x).put("y", a.y).put("inX", a.inX).put("inY", a.inY).put("outX", a.outX).put("outY", a.outY);
            }
            props.put("closed", local.closed());
            props.put("pathData", PenPaths.toPathData(local.anchors(), local.closed()));
            props.put("width", b[2] - b[0]);
            props.put("height", b[3] - b[1]);
            if (st.fill() == null) props.putNull("fill"); else props.put("fill", st.fill());
            props.put("stroke", st.stroke());
            props.put("strokeWidth", st.strokeWidth());
            props.put("opacity", st.opacity());
            if (st.dash() != null) props.put("dash", st.dash());
            props.put("visible", true);
            props.put("draggable", true);
            props.put("locked", false);

            String id = newId("path");
            ObjectNode node = F.objectNode();
            node.put("id", id);
            node.put("type", "path");
            node.put("parent", parentId);
            node.putArray("children");
            node.set("transform", transform(b[0] - ox, b[1] - oy, 0));
            node.set("properties", props);
            node.putObject("metadata").put("createdAt", now()).put("modifiedAt", now());
            nodes.set(id, node);
            if (group) ((ArrayNode) groupNode.get("children")).add(id);
            else ((ArrayNode) root.get("children")).add(id);
            ids.add(id);
        }
        return ids;
    }

    private static ObjectNode textDefaults(ToolArgs a) {
        ObjectNode p = F.objectNode();
        p.put("text", a.str("text"));
        p.put("fontSize", a.has("fontSize") ? a.number("fontSize") : 16.0);
        p.put("fontFamily", a.has("fontFamily") ? checkedFont(a.str("fontFamily")) : "Arial");
        p.put("fill", a.has("fill") ? a.str("fill") : "#000000");
        p.put("fontStyle", a.has("fontStyle") ? a.str("fontStyle") : "normal");
        p.put("width", a.has("width") ? a.number("width") : 200.0);
        p.put("align", a.has("align") ? a.str("align") : "left");
        p.put("vAlign", "top");
        p.put("lineSpacing", 1.15);
        p.put("letterSpacing", 0);
        p.put("curve", "None");
        p.put("curveAmount", 0);
        p.put("bgFill", "transparent");
        p.put("bgCornerRadius", 0);
        p.put("bgPadding", 0);
        p.put("bgStroke", "transparent");
        p.put("bgStrokeWidth", 0);
        p.put("listStyle", "none");
        p.put("indent", 0);
        ObjectNode shadow = p.putObject("textShadow");
        shadow.put("enabled", false).put("color", "#000000").put("x", 2).put("y", 2);
        return p;
    }

    // ---- updating --------------------------------------------------------------------------------------

    /** Applies one {@code update_nodes} item. Returns nothing; throws {@link McpToolException} with a fixable message. */
    public static void updateNode(ObjectNode graph, boolean poster, ToolArgs u) {
        String nodeId = u.str("nodeId");
        JsonNode found = graph.path("nodes").get(nodeId);
        if (found == null || !found.isObject()) throw new McpToolException("Node not found: " + nodeId + ". Use list_nodes for ids.");
        ObjectNode node = (ObjectNode) found;
        if ("root".equals(node.path("type").asText())) throw new McpToolException("The slide root cannot be edited.");
        if (node.path("properties").path("locked").asBoolean(false)) {
            throw new McpToolException("Node " + nodeId + " is locked by the user; unlock it in SciSketch to edit it.");
        }
        ObjectNode props = node.withObject("properties");
        ObjectNode tr = node.withObject("transform");
        String type = node.path("type").asText();

        List<String> changed = new ArrayList<>();
        for (ToolArg declared : UPDATE_ITEM) {
            if (!declared.name().equals("nodeId") && u.has(declared.name())) changed.add(declared.name());
        }
        if (changed.isEmpty()) throw new McpToolException("No changes given for node " + nodeId + ".");
        if (poster) {
            if (!type.equals("text")) {
                // A section/title banner/image frame has no text styling of its own: writing it here would be accepted and then do nothing visible.
                throw new McpToolException("Node " + nodeId + " is a " + node.path("subType").asText(type) + ", not a text block. "
                        + "Use style_poster_node for backgrounds, padding and header colours of sections, banners and image frames, or style_poster for the whole poster.");
            }
            for (String f : changed) {
                if (!POSTER_EDITABLE.contains(f)) {
                    throw new McpToolException("On a poster only text styling can be changed (" + String.join(", ", POSTER_EDITABLE)
                            + "); '" + f + "' is controlled by the poster layout.");
                }
            }
        }
        if (!poster) {
            for (String f : changed) {
                if (POSTER_ONLY.contains(f)) throw new McpToolException("'" + f + "' only applies to poster text (illustration text has its own spacing and alignment).");
            }
            if (u.has("align") && u.str("align").equals("justify")) throw new McpToolException("'justify' only applies to poster text.");
        }
        if (u.has("text") && !type.equals("text")) throw new McpToolException("Node " + nodeId + " is a " + type + ", not a text node.");

        if (isLine(type)) {
            updateLine(node, u);
            applyStyle(props, u);
            node.withObject("metadata").put("modifiedAt", now());
            return;
        }
        if (u.has("x2") || u.has("y2")) throw new McpToolException("x2/y2 only apply to lines and arrows.");

        double w = props.path("width").asDouble(0);
        double h = props.path("height").asDouble(0);
        boolean centred = isCentred(type);

        if (u.has("width") || u.has("height")) {
            if (poster) throw new McpToolException("Resizing is not supported on posters.");
            if (type.equals("path") || type.equals("group")) {
                // width/height are only the stored bounding box; the geometry would not change, so the call would "work" and do nothing
                throw new McpToolException("A pen path or group can't be resized with update_nodes; redraw it with draw_paths using `scale`, or move it with x/y.");
            }
            double nw = u.has("width") ? u.number("width") : w;
            double nh = u.has("height") ? u.number("height") : h;
            double oldLeft = tr.path("x").asDouble() - (centred ? w / 2 : 0);
            double oldTop = tr.path("y").asDouble() - (centred ? h / 2 : 0);
            applySize(props, type, nw, nh);
            w = nw;
            h = nh;
            // keep the top-left corner where it was
            tr.put("x", oldLeft + (centred ? w / 2 : 0));
            tr.put("y", oldTop + (centred ? h / 2 : 0));
        }
        if (u.has("x")) tr.put("x", u.number("x") + (centred ? w / 2 : 0));
        if (u.has("y")) tr.put("y", u.number("y") + (centred ? h / 2 : 0));
        if (u.has("rotation")) tr.put("rotation", u.number("rotation"));

        if (poster) applyPosterTextStyle(props, u); else applyStyle(props, u);
        node.withObject("metadata").put("modifiedAt", now());
    }

    /**
     * Poster text nodes keep their styling under different names than illustration text (see posterReducer.js
     * getDefaultTextProperties): colour is {@code textColor} (their {@code fill} is the block background), alignment is
     * {@code textAlign} and boldness is {@code fontWeight}. Writing the illustration names would silently do nothing.
     */
    private static void applyPosterTextStyle(ObjectNode props, ToolArgs u) {
        if (u.has("text")) props.put("text", u.str("text"));
        if (u.has("fontSize")) props.put("fontSize", u.number("fontSize"));
        if (u.has("fontFamily")) {
            String wanted = u.str("fontFamily");
            String font = POSTER_FONTS.stream().filter(f -> f.equalsIgnoreCase(wanted.trim())).findFirst()
                    .orElseThrow(() -> new McpToolException("Poster text can use " + String.join(", ", POSTER_FONTS) + " (the editor's Font menu); '" + wanted + "' is not one of them."));
            props.put("fontFamily", font);
        }
        if (u.has("fill")) props.put("textColor", u.str("fill"));
        if (u.has("align")) props.put("textAlign", u.str("align"));
        if (u.has("fontStyle")) {
            // the editor keeps boldness in fontWeight and italics in fontStyle (TextSettings.jsx toggleDecoration)
            String style = u.str("fontStyle");
            props.put("fontWeight", style.contains("bold") ? "bold" : "normal");
            props.put("fontStyle", style.contains("italic") ? "italic" : "normal");
        }
        if (u.has("lineHeight")) props.put("lineHeight", u.number("lineHeight"));
        if (u.has("verticalAlign")) props.put("verticalAlign", u.str("verticalAlign"));
        if (u.has("listStyle")) props.put("listStyle", u.str("listStyle"));
        if (u.has("textDecoration")) props.put("textDecoration", u.str("textDecoration"));
    }

    /** Style fields common to every node type. */
    private static void applyStyle(ObjectNode props, ToolArgs u) {
        if (u.has("text")) props.put("text", u.str("text"));
        if (u.has("fontSize")) props.put("fontSize", u.number("fontSize"));
        if (u.has("fontFamily")) props.put("fontFamily", checkedFont(u.str("fontFamily")));
        if (u.has("fontStyle")) props.put("fontStyle", u.str("fontStyle"));
        if (u.has("align")) props.put("align", u.str("align"));
        if (u.has("fill")) props.put("fill", u.str("fill"));
        if (u.has("stroke")) props.put("stroke", u.str("stroke"));
        if (u.has("strokeWidth")) props.put("strokeWidth", u.number("strokeWidth"));
        if (u.has("cornerRadius")) props.put("cornerRadius", u.number("cornerRadius"));
        if (u.has("opacity")) props.put("opacity", u.number("opacity"));
    }

    private static boolean isLine(String type) {
        return type.equals("line") || type.equals("arrow");
    }

    /**
     * Absolute [startX, startY, endX, endY] of a straight line node, using the editor's drawing rule: each point p is
     * drawn at (transform + p - 2*mid), where mid is the centre of the points' bounding box.
     */
    private static double[] lineEnds(ObjectNode node) {
        JsonNode pts = node.path("properties").path("points");
        int n = pts.size();
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (int i = 0; i + 1 < n; i += 2) {
            minX = Math.min(minX, pts.get(i).asDouble());
            maxX = Math.max(maxX, pts.get(i).asDouble());
            minY = Math.min(minY, pts.get(i + 1).asDouble());
            maxY = Math.max(maxY, pts.get(i + 1).asDouble());
        }
        double midX = (minX + maxX) / 2;
        double midY = (minY + maxY) / 2;
        double tx = node.path("transform").path("x").asDouble();
        double ty = node.path("transform").path("y").asDouble();
        return new double[] {
                tx + pts.get(0).asDouble() - 2 * midX, ty + pts.get(1).asDouble() - 2 * midY,
                tx + pts.get(n - 2).asDouble() - 2 * midX, ty + pts.get(n - 1).asDouble() - 2 * midY};
    }

    private static void updateLine(ObjectNode node, ToolArgs u) {
        if (u.has("width") || u.has("height")) throw new McpToolException("Lines are resized by moving their end points: use x2 and y2.");
        if (u.has("rotation")) throw new McpToolException("Rotate a line by changing its end points (x, y, x2, y2).");
        if (u.has("text") || u.has("cornerRadius") || u.has("fontSize") || u.has("fontFamily") || u.has("fontStyle") || u.has("align")) {
            throw new McpToolException("That field does not apply to lines.");
        }
        boolean moves = u.has("x") || u.has("y") || u.has("x2") || u.has("y2");
        if (!moves) return;
        ObjectNode props = node.withObject("properties");
        ObjectNode tr = node.withObject("transform");
        double[] e = lineEnds(node);
        double sx = u.has("x") ? u.number("x") : e[0];
        double sy = u.has("y") ? u.number("y") : e[1];
        boolean reshapes = u.has("x2") || u.has("y2");
        if (!reshapes) {
            // Move the whole line, keeping its shape: shift the node by the start-point delta.
            tr.put("x", tr.path("x").asDouble() + (sx - e[0]));
            tr.put("y", tr.path("y").asDouble() + (sy - e[1]));
            return;
        }
        if (props.path("points").size() != 4) throw new McpToolException("Only straight two-point lines can be re-aimed with x2/y2.");
        double ex = u.has("x2") ? u.number("x2") : e[2];
        double ey = u.has("y2") ? u.number("y2") : e[3];
        ArrayNode pts = props.putArray("points");
        pts.add(0).add(0).add(ex - sx).add(ey - sy);
        props.put("width", Math.max(Math.abs(ex - sx), 1));
        props.put("height", Math.max(Math.abs(ey - sy), 1));
        tr.put("x", ex);   // the node sits at the end point (see addShape)
        tr.put("y", ey);
    }

    private static void applySize(ObjectNode props, String type, double w, double h) {
        props.put("width", w);
        props.put("height", h);
        switch (type) {
            case "circle" -> props.put("radius", Math.min(w, h) / 2);
            case "regularPolygon" -> props.put("radius", Math.min(w, h) / 2);
            case "star" -> {
                props.put("outerRadius", Math.min(w, h) / 2);
                props.put("innerRadius", Math.min(w, h) / 4);
            }
            default -> { /* rect, diamond, text, ...: width/height are used directly */ }
        }
    }

    /** Shape types whose transform origin is their centre rather than their top-left corner. */
    private static boolean isCentred(String type) {
        return switch (type) {
            case "circle", "regularPolygon", "diamond", "star" -> true;
            default -> false;
        };
    }

    // ---- removing ----------------------------------------------------------------------------------------

    /** Removes {@code nodeId} and everything under it. Returns how many nodes were removed. */
    public static int removeNode(ObjectNode graph, boolean poster, String nodeId) {
        if (poster) throw new McpToolException("Removing objects from a poster is not supported (it would break the poster layout). Use the SciSketch editor.");
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        JsonNode node = nodes.get(nodeId);
        if (node == null) throw new McpToolException("Node not found: " + nodeId + ".");
        if (nodeId.equals(graph.path("root").asText()) || "root".equals(node.path("type").asText())) {
            throw new McpToolException("The slide root cannot be removed.");
        }
        Set<String> doomed = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(nodeId);
        while (!queue.isEmpty() && doomed.size() <= MAX_NODES_PER_GRAPH) {
            String id = queue.poll();
            if (!doomed.add(id)) continue;
            JsonNode n = nodes.get(id);
            if (n != null) for (JsonNode c : n.path("children")) queue.add(c.asText());
        }
        for (String id : doomed) {
            JsonNode n = nodes.get(id);
            if (n != null && n.path("properties").path("locked").asBoolean(false)) {
                throw new McpToolException("Node " + id + " is locked by the user; unlock it in SciSketch first.");
            }
        }
        String parentId = node.path("parent").asText(null);
        JsonNode parent = parentId == null ? null : nodes.get(parentId);
        if (parent != null && parent.path("children") instanceof ArrayNode kids) {
            for (Iterator<JsonNode> it = kids.elements(); it.hasNext();) {
                if (nodeId.equals(it.next().asText())) it.remove();
            }
        }
        doomed.forEach(nodes::remove);
        return doomed.size();
    }

    // ---- reading ----------------------------------------------------------------------------------------

    /** A bounded, flattened view of a graph's content nodes for the model (no full property dumps). */
    public static List<ObjectNode> listNodes(ObjectNode graph, int offset, int limit) {
        List<ObjectNode> out = new ArrayList<>();
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        int i = 0;
        for (Iterator<JsonNode> it = nodes.elements(); it.hasNext();) {
            JsonNode n = it.next();
            if ("root".equals(n.path("type").asText())) continue;
            if (i++ < offset) continue;
            if (out.size() >= limit) break;
            JsonNode p = n.path("properties");
            JsonNode t = n.path("transform");
            ObjectNode o = F.objectNode();
            o.put("id", n.path("id").asText());
            o.put("type", n.path("type").asText());
            if (n.path("subType").isTextual()) o.put("subType", n.path("subType").asText());
            if (n.path("parent").isTextual()) o.put("parent", n.path("parent").asText());
            String nodeType = n.path("type").asText();
            boolean centred = isCentred(nodeType);
            double w = p.path("width").asDouble(0);
            double h = p.path("height").asDouble(0);
            if (isLine(nodeType) && p.path("points").size() >= 4 && n instanceof ObjectNode ln) {
                double[] e = lineEnds(ln);
                o.put("x", round(e[0]));
                o.put("y", round(e[1]));
                o.put("x2", round(e[2]));
                o.put("y2", round(e[3]));
            } else {
                o.put("x", round(t.path("x").asDouble() - (centred ? w / 2 : 0)));
                o.put("y", round(t.path("y").asDouble() - (centred ? h / 2 : 0)));
                if (w > 0) o.put("width", round(w));
                if (h > 0) o.put("height", round(h));
            }
            if (t.path("rotation").asDouble() != 0) o.put("rotation", round(t.path("rotation").asDouble()));
            if (p.path("fill").isTextual()) o.put("fill", p.path("fill").asText());
            if (p.path("stroke").isTextual()) o.put("stroke", p.path("stroke").asText());
            String text = n.path("text").isTextual() ? n.path("text").asText() : p.path("text").asText(null);
            if (text != null) o.put("text", text.length() > 120 ? text.substring(0, 120) + "…" : text);
            if (p.path("locked").asBoolean(false)) o.put("locked", true);
            out.add(o);
        }
        return out;
    }

    public static int contentNodeCount(ObjectNode graph) {
        int n = 0;
        for (JsonNode node : graph.path("nodes")) if (!"root".equals(node.path("type").asText())) n++;
        return n;
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private static ObjectNode transform(double x, double y, double rotation) {
        ObjectNode t = F.objectNode();
        t.put("x", x);
        t.put("y", y);
        t.put("rotation", rotation);
        t.put("scaleX", 1);
        t.put("scaleY", 1);
        t.put("skewX", 0);
        t.put("skewY", 0);
        return t;
    }

    private static String checkedFont(String font) {
        if (!FONT.matcher(font).matches()) throw new McpToolException("'fontFamily' may only contain letters, digits, spaces, commas, hyphens and underscores.");
        return font;
    }

    private static String newId(String type) {
        return type + "-" + System.currentTimeMillis() + "-" + randomSuffix(7);
    }

    private static String randomSuffix(int n) {
        String alphabet = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        return sb.toString();
    }

    private static String now() {
        return Instant.now().toString();
    }

    private static double orZero(Double d) {
        return d == null ? 0 : d;
    }

    private static double round(double d) {
        return Math.round(d * 100.0) / 100.0;
    }
}
