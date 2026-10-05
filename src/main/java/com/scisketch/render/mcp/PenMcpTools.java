package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.scene.PenPaths;
import com.scisketch.render.mcp.scene.SceneOps;
import com.scisketch.render.mcp.scene.SketchEditor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code draw_paths}: the illustration's Pen tool for Claude. The editor's pen places anchors (with optional Bezier handles) and
 * commits one {@code path} node; this tool accepts the same anchors, or a standard SVG path string (which models write well), and writes
 * the same node, so everything drawn here can be edited point by point in the editor afterwards. That makes any custom drawing possible:
 * curves, blobs, organelles, cells, arrows with curved shafts, icons, outlines, hand-drawn style figures.
 *
 * <p>Geometry is {@link PenPaths} (a port of the editor's {@code PathGeometry.js}); the edit goes through {@link SketchEditor}
 * (revision check, per-sketch lock, saved via the normal scene-graph save), all-or-nothing.</p>
 */
@Component
public class PenMcpTools implements McpToolProvider {
    private static final String EDITOR_NOTE = "Saved straight to the sketch; if the user has it open in the editor their next autosave can overwrite it, "
            + "so ask them to close or reload it first.";
    private static final double DEFAULT_STROKE_WIDTH = 2;
    private static final String DEFAULT_STROKE = "#334155";   // the editor's pen defaults
    private static final String DEFAULT_FILL = "#c8c8e8";
    private static final int MAX_NEW_NODES = 120;

    private static final ToolArg SKETCH_ID = ToolArg.id("sketchId", "The illustration", true);
    private static final ToolArg REVISION = ToolArg.requiredString("revision",
            "The `revision` from your latest get_sketch_outline / list_nodes / edit result.", 32);
    private static final ToolArg SLIDE_ID = ToolArg.id("slideId", "The slide to draw on (default: the first slide)", false);

    private static final List<ToolArg> POINT = List.of(
            ToolArg.number("x", "Anchor x", -PenPaths.LIMIT, PenPaths.LIMIT, true),
            ToolArg.number("y", "Anchor y", -PenPaths.LIMIT, PenPaths.LIMIT, true),
            ToolArg.number("inX", "Incoming handle, x offset FROM this anchor (curves arriving here)", -PenPaths.LIMIT, PenPaths.LIMIT, false),
            ToolArg.number("inY", "Incoming handle, y offset from this anchor", -PenPaths.LIMIT, PenPaths.LIMIT, false),
            ToolArg.number("outX", "Outgoing handle, x offset from this anchor (curves leaving here)", -PenPaths.LIMIT, PenPaths.LIMIT, false),
            ToolArg.number("outY", "Outgoing handle, y offset from this anchor", -PenPaths.LIMIT, PenPaths.LIMIT, false));

    private static final List<ToolArg> PATH = List.of(
            ToolArg.objectList("points", "PEN ANCHORS in order (give this OR svgPath). Two anchors with no handles make a straight line; "
                    + "handles bend the segment between neighbouring anchors", 0, PenPaths.MAX_ANCHORS_PER_PATH, POINT),
            ToolArg.text("svgPath", "An SVG path string instead of points, e.g. \"M 10 10 C 40 0 60 0 90 10 L 90 60 Z\". Supports M L H V C S Q T A Z, "
                    + "absolute and relative. Several subpaths (M ... M ...) become several strokes sharing this style", PenPaths.MAX_SVG_CHARS),
            ToolArg.enumOf("closed", "For `points`: yes joins the last anchor back to the first (a fillable shape), no leaves it open (default no). "
                    + "SVG paths are closed by their own Z", "no", "yes", "no"),
            ToolArg.color("fill", "Fill colour. Closed shapes default to the pen's soft lavender #c8c8e8, open strokes to no fill. "
                    + "#RRGGBB00 means no fill"),
            ToolArg.color("stroke", "Line colour (default #334155)"),
            ToolArg.number("strokeWidth", "Line width in px (default 2; 0 = no outline)", 0, 100, false),
            ToolArg.number("opacity", "0 (invisible) to 1 (default)", 0, 1, false),
            ToolArg.number("dash", "Dashed line: dash and gap length in px (default solid)", 0, 100, false),
            ToolArg.number("x", "Move the whole stroke right by this much, after scaling (default 0)", -PenPaths.LIMIT, PenPaths.LIMIT, false),
            ToolArg.number("y", "Move the whole stroke down by this much, after scaling (default 0)", -PenPaths.LIMIT, PenPaths.LIMIT, false),
            ToolArg.number("scale", "Multiply every coordinate and handle by this (default 1): draw in a convenient 0-100 box, then scale it up", 0.001, 1000, false));

    private final SketchEditor editor;

    public PenMcpTools(SketchEditor editor) {
        this.editor = editor;
    }

    @Override
    public List<McpTool> tools() {
        return List.of(McpTool.write("draw_paths", "Draw custom shapes with the pen tool",
                "Draw freeform vector shapes on an illustration slide, exactly like the editor's Pen tool (the result is ordinary `path` objects the user can "
                        + "reshape point by point). Use it for anything the preset shapes can't make: smooth blobs, cells, organelles, curved arrows, leaves, "
                        + "icons, outlines, characters. Give each stroke as `svgPath` (an SVG path string: M/L/H/V/C/S/Q/T/A/Z) or as pen `points` with optional "
                        + "Bezier handles (handles are offsets from their own anchor; a curve between A and B uses A's out-handle and B's in-handle). "
                        + "Coordinates are slide pixels from the top-left (default slide 960x672, y grows downward). Up to " + SceneOps.MAX_BATCH + " strokes per call, "
                        + "applied atomically; strokes are layered in order (later ones on top), so draw the body first and details after. "
                        + "A closed stroke is filled (fill defaults to #c8c8e8; set `fill`), an open one is only an outline. Tips: build a figure from several strokes "
                        + "(body, eyes, highlights); use `scale`/`x`/`y` to draw in a small box and place it; set `group` to yes so the whole drawing moves as one object. "
                        + "Check the result with render_slide and refine. To change a drawn stroke's colours use update_nodes; to change its shape draw it again "
                        + "and remove the old one. " + EDITOR_NOTE,
                "sketch:write", false,
                List.of(SKETCH_ID, REVISION, SLIDE_ID,
                        ToolArg.objectList("paths", "The strokes to draw", 1, SceneOps.MAX_BATCH, PATH),
                        ToolArg.enumOf("group", "yes: put everything drawn in this call into one group so it moves as a unit (default no)", "no", "yes", "no")),
                (userId, a) -> draw(userId, a)));
    }

    private Object draw(String userId, ToolArgs a) {
        // Everything is validated and built before the sketch is touched, so a bad stroke saves nothing.
        List<PenPaths.Contour> contours = new ArrayList<>();
        List<SceneOps.PenStyle> styles = new ArrayList<>();
        int index = 0;
        for (ToolArgs p : a.list("paths")) {
            try {
                collect(p, contours, styles);
            } catch (McpToolException e) {
                throw new McpToolException("paths[" + index + "]: " + e.getMessage());
            }
            index++;
        }
        if (contours.size() > MAX_NEW_NODES) {
            throw new McpToolException("That is " + contours.size() + " strokes; draw at most " + MAX_NEW_NODES + " per call.");
        }

        SketchEditor.EditResult r = editor.edit(userId, a.str("sketchId"), a.str("revision"), (doc, poster) -> {
            if (poster) throw new McpToolException("Posters have no pen tool; draw on an illustration slide and import it onto the poster with add_poster_image.");
            SceneOps.bootstrapIllustration(doc);
            ObjectNode graph = SceneOps.graphFor(doc, false, a.str("slideId"));
            boolean group = "yes".equals(a.str("group")) && contours.size() > 1;
            List<String> ids = SceneOps.addPaths(graph, contours, styles, group);

            List<Map<String, Object>> created = new ArrayList<>();
            int first = group ? 1 : 0;
            if (group) created.add(Map.of("id", ids.get(0), "kind", "group", "strokes", contours.size()));
            for (int i = 0; i < contours.size(); i++) {
                double[] b = contours.get(i).bounds();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", ids.get(first + i));
                m.put("kind", "path");
                m.put("closed", contours.get(i).closed());
                m.put("anchors", contours.get(i).anchors().size());
                m.put("x", round(b[0]));
                m.put("y", round(b[1]));
                m.put("width", round(b[2] - b[0]));
                m.put("height", round(b[3] - b[1]));
                created.add(m);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("slideId", a.has("slideId") ? a.str("slideId") : doc.path("layers").path(0).path("id").asText());
            out.put("created", created);
            return out;
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("revision", r.revision());
        @SuppressWarnings("unchecked") Map<String, Object> result = (Map<String, Object>) r.result();
        out.putAll(result);
        out.put("saved", true);
        return out;
    }

    /** Turns one `paths` item into strokes in slide coordinates, each with its style. */
    private static void collect(ToolArgs p, List<PenPaths.Contour> contours, List<SceneOps.PenStyle> styles) {
        boolean hasPoints = p.has("points") && !p.list("points").isEmpty();
        boolean hasSvg = p.has("svgPath");
        if (hasPoints == hasSvg) throw new McpToolException("give exactly one of `points` or `svgPath`.");

        List<PenPaths.Contour> parsed = new ArrayList<>();
        if (hasSvg) {
            parsed.addAll(PenPaths.parseSvgPath(p.str("svgPath")));
        } else {
            List<ToolArgs> pts = p.list("points");
            if (pts.size() < 2) throw new McpToolException("a stroke needs at least two points.");
            List<PenPaths.Anchor> anchors = new ArrayList<>();
            for (ToolArgs pt : pts) {
                anchors.add(new PenPaths.Anchor(pt.number("x"), pt.number("y"), num(pt, "inX"), num(pt, "inY"), num(pt, "outX"), num(pt, "outY")));
            }
            parsed.add(new PenPaths.Contour(anchors, "yes".equals(p.str("closed"))));
        }

        double scale = p.has("scale") ? p.number("scale") : 1;
        double dx = p.has("x") ? p.number("x") : 0;
        double dy = p.has("y") ? p.number("y") : 0;
        for (PenPaths.Contour c : parsed) {
            PenPaths.Contour placed = c.transformed(scale, dx, dy);
            for (PenPaths.Anchor an : placed.anchors()) PenPaths.checkRange(an);
            contours.add(placed);
            String fill;
            if (p.has("fill")) fill = isTransparent(p.str("fill")) ? null : p.str("fill");
            else fill = placed.closed() ? DEFAULT_FILL : null;
            styles.add(new SceneOps.PenStyle(fill, p.has("stroke") ? p.str("stroke") : DEFAULT_STROKE,
                    p.has("strokeWidth") ? p.number("strokeWidth") : DEFAULT_STROKE_WIDTH,
                    p.has("opacity") ? p.number("opacity") : 1,
                    p.has("dash") && p.number("dash") > 0 ? p.number("dash") : null));
        }
    }

    private static double num(ToolArgs t, String name) {
        return t.has(name) ? t.number(name) : 0;
    }

    private static boolean isTransparent(String colour) {
        return colour.length() == 9 && colour.endsWith("00");
    }

    private static double round(double d) {
        return Math.round(d * 100.0) / 100.0;
    }
}
