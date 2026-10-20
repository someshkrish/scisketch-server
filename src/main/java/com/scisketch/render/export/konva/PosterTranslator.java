package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.scisketch.render.export.konva.Js.*;
import static com.scisketch.render.export.konva.ShapeTranslator.node;
import static com.scisketch.render.export.konva.ShapeTranslator.nodeWith;

/**
 * Posters: a port of how the editor lays out and draws a poster (client {@code features/poster}: {@code layoutEngine.ts}
 * ({@code computeAllSectionLayouts}), {@code canvasAreaUtils.js}, {@code RenderPosterLayoutBlock.jsx}, the {@code SectionNode},
 * {@code TitleNode}, {@code TextNode} and {@code ImageNode} components, and the poster branch of {@code CanvasArea.jsx}).
 *
 * <p>A poster is one document: a grid of sections ({@code layoutState}, in grid cells), each holding its own grid of blocks
 * ({@code properties.contentLayoutState}). Pixel rectangles come from the same arithmetic the editor uses. The editor draws a poster at
 * zoom 16 (see {@code POSTER_INITIAL_ZOOM}), and a few of its sizes scale with the inverse of the zoom ({@code invScale}); that
 * is reproduced here so an export looks the same as the editor's.</p>
 */
final class PosterTranslator {
    /** posterConstants.js: DPI measured in a browser falls back to 96 headless; GAP = 0.75in; header = 0.75in. */
    private static final double DPI = 96;
    private static final double GAP = 0.75 * DPI;
    private static final double DEFAULT_HEADER_HEIGHT = 0.75 * DPI;
    /** Canvas.jsx: a poster starts at zoom 16 and the export page never changes it. */
    private static final double ZOOM = 16;
    private static final double INV = 1 / (ZOOM / 100);

    private static final String BRAND_PRIMARY = "#2D4A3E";
    private static final String BRAND_BORDER = "#D1D5D0";
    private static final String BRAND_SURFACE_LIGHT = "#F2FBF7";

    private PosterTranslator() {
    }

    // ── small builders ──────────────────────────────────────────────────────────────────────────────────────────────────────────

    /** attrs("k", v, ...): null / UNDEFINED values are left out. */
    private static ObjectNode a(Object... kv) {
        ObjectNode o = obj();
        for (int i = 0; i < kv.length; i += 2) {
            String k = (String) kv[i];
            Object v = kv[i + 1];
            if (v == null) continue;
            if (v instanceof JsonNode jn) set(o, k, jn);
            else if (v instanceof Double dd) set(o, k, dd);
            else if (v instanceof Integer ii) set(o, k, ii.doubleValue());
            else if (v instanceof Boolean bb) o.put(k, bb);
            else o.put(k, v.toString());
        }
        return o;
    }

    private static JsonNode rect(Object... kv) {
        return node("Rect", a(kv));
    }

    // ── the grid arithmetic (layoutEngine.ts) ───────────────────────────────────────────────────────────────────────────────────

    private static double colWidth(double containerWidth, double numCols, double gap) {
        double usable = containerWidth - 2 * gap;
        return Math.max(1, (usable - (numCols - 1) * gap) / numCols);
    }

    private static double rowHeight(double containerHeight, double numRows, double gap) {
        double usable = containerHeight - 2 * gap;
        return Math.max(1, (usable - (numRows - 1) * gap) / numRows);
    }

    /** A grid cell placed on the canvas: its own cell fields plus the pixel rectangle. */
    private record Placed(JsonNode cell, double x, double y, double width, double height) {
        double col() {
            return d(get(cell, "col"));
        }

        double row() {
            return d(get(cell, "row"));
        }

        double colSpan() {
            return d(get(cell, "colSpan"));
        }
    }

    /** {@code computeAllSectionLayouts}: pixel rectangles for every cell of {@code layoutState}, keyed by the cell's own id. */
    private static Map<String, Placed> computeAll(JsonNode layoutState, double width, double height, double numCols, double numRows, double gap) {
        double colW = colWidth(width, numCols, gap);
        double rowH = rowHeight(height, numRows, gap);
        Map<String, Placed> out = new LinkedHashMap<>();
        if (layoutState == null || !layoutState.isObject()) return out;
        for (JsonNode cell : layoutState) {
            String id = get(cell, "id").asText(null);
            JsonNode l = id == null ? UNDEFINED : get(layoutState, id);
            double x = 0, y = 0, w = 0, h = 0;
            if (l.isObject()) {
                x = gap + d(get(l, "col")) * (colW + gap);
                y = gap + d(get(l, "row")) * (rowH + gap);
                w = d(get(l, "colSpan")) * colW + (d(get(l, "colSpan")) - 1) * gap;
                h = d(get(l, "rowSpan")) * rowH + (d(get(l, "rowSpan")) - 1) * gap;
            }
            if (id != null) out.put(id, new Placed(cell, x, y, w, h));
        }
        return out;
    }

    /** {@code getRenderedPosterBlockBoundsForLayout}: titles bleed to the canvas edge, and a section can have its own gap. */
    private static double[] renderedBounds(JsonNode node, Placed p, double posterGap, double totalCols) {
        double x = p.x, y = p.y, w = p.width, h = p.height;
        if ("title".equals(get(node, "subType").asText(null))) {
            boolean topLeftMost = p.col() == 0 && p.row() == 0;
            boolean rightMost = p.col() + p.colSpan() >= (totalCols == 0 ? 1 : totalCols);
            if (topLeftMost) {
                x -= posterGap;
                y -= posterGap;
                w += posterGap;
                if (rightMost) w += posterGap;
                else w += posterGap / 2;
                h += posterGap;
                h += posterGap / 2;
            } else {
                x -= posterGap / 2;
                y -= posterGap / 2;
                w += posterGap;
                h += posterGap;
            }
        }
        JsonNode sectionGap = get(get(node, "properties"), "sectionGap");
        if (!isUndefined(sectionGap)) {
            double adjustment = (d(sectionGap) - posterGap) / 2;
            x += adjustment;
            y += adjustment;
            w = Math.max(0, w - 2 * adjustment);
            h = Math.max(0, h - 2 * adjustment);
        }
        return new double[]{x, y, w, h};
    }

    // ── the poster stage ────────────────────────────────────────────────────────────────────────────────────────────────────────

    static ObjectNode stage(JsonNode slide, JsonNode nodes, String root, double width, double height, JsonNode colour) {
        ObjectNode stageAttrs = a("width", width, "height", height);

        ObjectNode bg = a("x", 0.0, "y", 0.0, "width", width, "height", height, "fill", colour, "name", "canvas-background", "listening", false);
        List<JsonNode> background = new ArrayList<>();
        background.add(node("Rect", bg));
        JsonNode bgImage = get(slide, "backgroundImage");
        if (truthy(bgImage)) {
            background.add(node("Image", a("url", bgImage, "width", width, "height", height, "x", 0.0, "y", 0.0, "listening", false, "name", "export-ignore-but-maybe-not")));
        }

        List<JsonNode> scene = new ArrayList<>();
        JsonNode rootNode = nodes.get(root);
        JsonNode rootChildren = get(rootNode, "children");
        if (!rootChildren.isArray() || rootChildren.size() == 0) {
            scene.add(emptyPoster(width, height));
        } else {
            JsonNode settings = get(slide, "settings");
            double gap = d(nullish(get(settings, "gap"), num(GAP)));
            double numCols = d(or(get(slide, "numCols"), 1));
            double numRows = d(or(get(slide, "numRows"), 1));
            Map<String, Placed> sections = computeAll(get(slide, "layoutState"), width, height, numCols, numRows, gap);
            for (JsonNode childId : rootChildren) {
                JsonNode n = nodes.get(childId.asText());
                if (n == null) continue; // the editor would throw here; there is nothing to draw
                String sub = get(n, "subType").asText("");
                if (!sub.equals("section") && !sub.equals("title")) continue;
                scene.add(block(n, nodes, sections.get(n.get("id").asText()), width, height, settings, gap, numCols, numRows));
            }
        }

        ObjectNode layer0 = a("listening", false);
        ObjectNode layer1 = a("listening", false);
        return nodeWith("Stage", stageAttrs, List.<JsonNode>of(nodeWith("Layer", layer0, background), nodeWith("Layer", layer1, scene)));
    }

    /** RenderEmptyCanvas: the editor draws its "add a layout" prompt even in an export. */
    private static JsonNode emptyPoster(double width, double height) {
        JsonNode circle = node("Circle", a("x", width / 2, "y", height / 2 - 11 * INV, "radius", 14 * INV, "fill", BRAND_SURFACE_LIGHT));
        JsonNode plus = node("Text", a("text", "+", "x", width / 2 - 14 * INV, "y", height / 2 - 14 * INV - 11 * INV, "width", 28 * INV, "height", 28 * INV,
                "align", "center", "verticalAlign", "middle", "fontSize", 18 * INV, "fill", BRAND_PRIMARY, "listening", false));
        JsonNode label = node("Text", a("text", "Add or drop Layout component", "x", 0.0, "y", height / 2 + 22 * INV, "width", width, "align", "center",
                "fontSize", 12 * INV, "fill", BRAND_PRIMARY, "listening", false));
        return node("Group", a("x", 0.0, "y", 0.0, "listening", true), circle, plus, label);
    }

    // ── a section or title block (RenderPosterLayoutBlock + SectionNode / TitleNode) ───────────────────────────────────────────

    private static JsonNode block(JsonNode n, JsonNode nodes, Placed placed, double canvasW, double canvasH, JsonNode settings, double gap, double numCols, double numRows) {
        JsonNode props = get(n, "properties");
        boolean title = "title".equals(get(n, "subType").asText(null));

        Placed base = placed != null ? placed : new Placed(a("col", 0.0, "row", 0.0, "colSpan", numCols, "rowSpan", numRows), 0, 0, canvasW, canvasH);
        double[] layout = renderedBounds(n, base, gap, numCols);
        double x = layout[0], y = layout[1], width = layout[2], height = layout[3];

        List<JsonNode> childNodes = new ArrayList<>();
        for (JsonNode cid : get(n, "children")) {
            JsonNode c = nodes.get(cid.asText());
            if (c != null) childNodes.add(c);
        }
        JsonNode headerNode = null;
        if (!title) {
            for (JsonNode c : childNodes) {
                if ("header".equals(get(c, "subType").asText(null))) {
                    headerNode = c;
                    break;
                }
            }
        }
        JsonNode contentLayoutState = get(props, "contentLayoutState");
        double headerHeight = title ? 0 : (headerNode == null ? 0 : d(nullish(get(props, "headerHeight"), nullish(get(settings, "headerHeight"), num(DEFAULT_HEADER_HEIGHT)))));

        List<JsonNode> kids = new ArrayList<>();
        if (headerNode != null) kids.add(header(n, headerNode, width, headerHeight));
        kids.addAll(content(n, nodes, props, contentLayoutState, width, height, headerHeight));

        return title ? titleFrame(n, props, x, y, width, height, kids) : sectionFrame(n, props, x, y, width, height, headerHeight, kids);
    }

    private static boolean hasInset(JsonNode props, String side) {
        String s = Character.toUpperCase(side.charAt(0)) + side.substring(1);
        return !isUndefined(get(props, "border" + s + "InsetStart")) || !isUndefined(get(props, "border" + s + "InsetEnd"));
    }

    private static boolean hasCustomBorders(JsonNode props) {
        for (String side : new String[]{"top", "bottom", "left", "right"}) if (hasInset(props, side)) return true;
        return false;
    }

    private static List<String> edges(JsonNode props, String key) {
        JsonNode e = get(props, key);
        List<String> out = new ArrayList<>();
        if (truthy(e) && e.isArray()) e.forEach(v -> out.add(v.asText()));
        else out.addAll(List.of("top", "bottom", "left", "right"));
        return out;
    }

    /** getEdgePoints: where along an edge a border line starts and ends (percent insets). */
    private static double[] edgePoints(JsonNode props, String side, double total, boolean header) {
        String prefix = header ? "headerBorder" : "border";
        String s = Character.toUpperCase(side.charAt(0)) + side.substring(1);
        double startPct = d(nullish(get(props, prefix + s + "InsetStart"), num(0)));
        double endPct = d(nullish(get(props, prefix + s + "InsetEnd"), num(0)));
        return new double[]{(startPct / 100) * total, total - (endPct / 100) * total};
    }

    private static void borderLines(List<JsonNode> out, JsonNode props, List<String> edges, double w, double h, JsonNode color, JsonNode strokeWidth, boolean header, double bottomY) {
        for (String side : new String[]{"top", "bottom", "left", "right"}) {
            if (!edges.contains(side)) continue;
            double total = (side.equals("top") || side.equals("bottom")) ? w : h;
            double[] se = edgePoints(props, side, total, header);
            ObjectNode line = obj();
            switch (side) {
                case "top" -> line.set("points", arr(se[0], 0, se[1], 0));
                case "bottom" -> line.set("points", arr(se[0], bottomY, se[1], bottomY));
                case "left" -> line.set("points", arr(0, se[0], 0, se[1]));
                default -> line.set("points", arr(w, se[0], w, se[1]));
            }
            set(line, "stroke", color);
            set(line, "strokeWidth", strokeWidth);
            out.add(node("Line", line));
        }
    }

    private static JsonNode sectionFrame(JsonNode n, JsonNode props, double x, double y, double width, double height, double headerHeight, List<JsonNode> kids) {
        double bodyHeight = Math.max(0, height - headerHeight);
        JsonNode fillColor = or(get(props, "fillColor"), "#ffffff");
        JsonNode borderColor = or(get(props, "borderColor"), BRAND_BORDER);
        boolean isDefaultBorder = !truthy(get(props, "borderColor"));
        JsonNode borderWidth = nullish(get(props, "borderWidth"), num(1));
        JsonNode headerColor = or(get(props, "headerColor"), BRAND_PRIMARY);
        List<String> borderEdges = edges(props, "borderEdges");
        JsonNode headerBorderColor = or(get(props, "headerBorderColor"), "transparent");
        JsonNode headerBorderWidth = nullish(get(props, "headerBorderWidth"), num(1));
        List<String> headerBorderEdges = edges(props, "headerBorderEdges");
        boolean custom = hasCustomBorders(props);
        boolean fourEdges = borderEdges.size() == 4;

        List<JsonNode> children = new ArrayList<>();
        children.add(rect("width", width, "height", height, "fill", "rgba(0,0,0,0.001)"));
        children.add(rect("width", width, "height", height, "fill", fillColor, "stroke", (fourEdges && !custom) ? borderColor : null, "strokeWidth", borderWidth, "cornerRadius", 4.0));
        if (borderEdges.size() < 4 || custom) borderLines(children, props, borderEdges, width, height, borderColor, borderWidth, false, height);
        ObjectNode headerRect = a("width", width, "height", headerHeight, "fill", headerColor, "listening", false);
        headerRect.set("cornerRadius", arr(4, 4, 0, 0));
        children.add(node("Rect", headerRect));
        String hbc = headerBorderColor.asText("");
        if (!hbc.equals("transparent") && !hbc.equals("none")) {
            borderLines(children, props, headerBorderEdges, width, headerHeight, headerBorderColor, headerBorderWidth, true, headerHeight);
        }
        // exporting: the default dashed body outline is not drawn, and a default border is not stroked on the body
        ObjectNode body = a("y", headerHeight, "width", width, "height", bodyHeight, "fill", "transparent",
                "stroke", (fourEdges && !custom && !isDefaultBorder) ? borderColor : null, "strokeWidth", borderWidth);
        body.set("cornerRadius", arr(0, 0, 4, 4));
        children.add(node("Rect", body));
        children.addAll(kids);
        return nodeWith("Group", a("id", get(n, "id"), "name", "selectable poster-section", "x", x, "y", y), children);
    }

    private static JsonNode titleFrame(JsonNode n, JsonNode props, double x, double y, double width, double height, List<JsonNode> kids) {
        JsonNode fillColor = or(get(props, "fillColor"), BRAND_PRIMARY);
        JsonNode borderColor = or(get(props, "borderColor"), BRAND_BORDER);
        JsonNode borderWidth = nullish(get(props, "borderWidth"), num(0));
        List<String> borderEdges = edges(props, "borderEdges");
        boolean custom = hasCustomBorders(props);

        List<JsonNode> children = new ArrayList<>();
        children.add(rect("width", width, "height", height, "fill", "rgba(0,0,0,0.001)"));
        children.add(rect("width", width, "height", height, "fill", fillColor, "stroke", (borderEdges.size() == 4 && !custom) ? borderColor : null, "strokeWidth", borderWidth));
        if (borderEdges.size() < 4 || custom) borderLines(children, props, borderEdges, width, height, borderColor, borderWidth, false, height);
        children.addAll(kids);
        return nodeWith("Group", a("id", get(n, "id"), "name", "selectable poster-section", "x", x, "y", y), children);
    }

    // ── content blocks (getNestedPosterContentLayouts + the block switch of RenderPosterLayoutBlock) ─────────────────────────

    private static List<JsonNode> content(JsonNode section, JsonNode nodes, JsonNode props, JsonNode contentLayoutState, double width, double height, double headerHeight) {
        double contentGap = d(nullish(get(props, "contentMargin"), num(0)));
        double contentCols = d(or(get(props, "contentNumCols"), 1));
        double contentRows = d(or(get(props, "contentNumRows"), 1));
        double bodyW = width;
        double bodyH = Math.max(0, height - headerHeight);
        Map<String, Placed> laid = computeAll(contentLayoutState, bodyW, bodyH, contentCols, contentRows, contentGap);

        List<JsonNode> out = new ArrayList<>();
        for (Map.Entry<String, Placed> e : laid.entrySet()) {
            String childId = e.getKey();
            if (childId.endsWith("-header")) continue;
            Placed l = e.getValue();
            double cx = l.x;
            double cy = l.y + headerHeight; // 'local' space
            JsonNode child = nodes.get(childId);
            if (child == null) continue;
            JsonNode cp = get(child, "properties");
            String sub = get(child, "subType").asText("");

            if (sub.equals("imageContainer")) {
                out.add(node("Group", a("x", cx, "y", cy), imageFrame(child, cp, l.width, l.height)));
            } else if (sub.equals("caption") || sub.equals("text")) {
                out.add(textBlock(get(child, "id"), sub, cx, cy, l.width, l.height, cp,
                        get(cp, "text"), get(cp, "textColor"), get(cp, "backgroundFill")));
            }
            // 'empty' is an editor placeholder (not exported); anything else is not drawn
        }
        return out;
    }

    private static JsonNode header(JsonNode section, JsonNode headerNode, double width, double headerHeight) {
        JsonNode hp = get(headerNode, "properties");
        JsonNode sp = get(section, "properties");
        return textBlock(get(headerNode, "id"), "header", 0, 0, width, headerHeight, hp,
                or(get(hp, "text"), "HEADER"),
                or(or(get(hp, "textColor"), get(sp, "headerTextColor")), "#ffffff"),
                or(get(sp, "headerColor"), "transparent"));
    }

    // ── TextNode ────────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private record Flavor(double fontSize, String textColor, String align, String vAlign, double lineHeight) {
    }

    private static Flavor flavor(String sub) {
        return switch (sub) {
            case "header" -> new Flavor(48, "#ffffff", "center", "middle", 1);
            case "caption" -> new Flavor(24, BRAND_PRIMARY, "left", "top", 1);
            default -> new Flavor(30, BRAND_PRIMARY, "left", "top", 1.15);
        };
    }

    private static double pad(JsonNode p) {
        return isUndefined(p) ? 10 : toNumber(p);
    }

    private static JsonNode textBlock(JsonNode id, String sub, double x, double y, double width, double height, JsonNode p,
                                      JsonNode text, JsonNode textColor, JsonNode backgroundFill) {
        double safeWidth = Math.max(1, d(or(num(width), 0)));
        double safeHeight = Math.max(1, d(or(num(height), 0)));
        Flavor flavor = flavor(sub);
        String normalized = isString(text) ? text.textValue() : "";
        boolean isEmpty = normalized.trim().isEmpty();
        String actualText = normalized; // exporting: an empty text is empty, never the placeholder
        JsonNode fontFamily = or(get(p, "fontFamily"), "Roboto");
        double baseFontSize = d(or(get(p, "fontSize"), flavor.fontSize));
        double fontSize = isEmpty ? Math.min(baseFontSize, 18) : baseFontSize;
        JsonNode color = or(or(textColor, get(p, "fill")), flavor.textColor);
        JsonNode align = or(get(p, "textAlign"), flavor.align);
        JsonNode vAlign = or(get(p, "verticalAlign"), flavor.vAlign);
        double lineHeight = d(or(get(p, "lineHeight"), flavor.lineHeight));
        boolean transparentBg = isUndefined(backgroundFill) || "transparent".equals(backgroundFill.asText(null));

        JsonNode fontWeight = get(p, "fontWeight");
        boolean isBold = "bold".equals(fontWeight.asText(null)) || (!isEmpty && !truthy(fontWeight));
        boolean isItalic = "italic".equals(get(p, "fontStyle").asText(null));
        String fontStyle = ((isItalic ? "italic" : "") + " " + (isBold ? "bold" : "")).trim();
        if (fontStyle.isEmpty()) fontStyle = "normal";

        double pl = pad(get(p, "paddingLeft")), pr = pad(get(p, "paddingRight")), pt = pad(get(p, "paddingTop")), pb = pad(get(p, "paddingBottom"));

        List<JsonNode> children = new ArrayList<>();
        children.add(rect("width", safeWidth, "height", safeHeight, "fill", "rgba(0,0,0,0.001)"));
        if (!transparentBg) children.add(rect("width", safeWidth, "height", safeHeight, "fill", backgroundFill, "cornerRadius", 4.0, "listening", false));
        children.add(node("Text", a("text", actualText, "width", Math.max(0, safeWidth - pl - pr), "height", Math.max(0, safeHeight - pt - pb), "x", pl, "y", pt,
                "fontSize", fontSize, "fill", color, "fontStyle", fontStyle, "textDecoration", or(get(p, "textDecoration"), "none"), "fontFamily", fontFamily,
                "align", align, "verticalAlign", vAlign, "lineHeight", lineHeight, "visible", true)));
        return nodeWith("Group", a("id", id, "x", x, "y", y), children);
    }

    // ── ImageNode ───────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private static JsonNode imageFrame(JsonNode child, JsonNode p, double width, double height) {
        JsonNode url = get(p, "url");
        boolean hasUrl = truthy(url);
        List<JsonNode> children = new ArrayList<>();
        children.add(rect("width", width, "height", height, "fill", "rgba(0,0,0,0.001)"));
        ObjectNode frame = a("width", width, "height", height, "fill", or(get(p, "fillColor"), "transparent"), "stroke", "transparent", "strokeWidth", 0.0, "cornerRadius", 4 * INV);
        frame.set("dash", arr(5 * INV, 4 * INV));
        children.add(node("Rect", frame));

        ObjectNode clip = a("clipX", 0.0, "clipY", 0.0, "clipWidth", width, "clipHeight", height);
        JsonNode picture = null;
        if (hasUrl) {
            // the picture is placed from its natural size, known only once it has loaded: the lean page does that (leanFit)
            ObjectNode fit = obj();
            set(fit, "objectFit", or(get(p, "objectFit"), "fill"));
            set(fit, "imageScale", isUndefined(get(p, "imageScale")) ? num(1) : get(p, "imageScale"));
            set(fit, "offsetX", isUndefined(get(p, "imageOffsetX")) ? num(0) : get(p, "imageOffsetX"));
            set(fit, "offsetY", isUndefined(get(p, "imageOffsetY")) ? num(0) : get(p, "imageOffsetY"));
            set(fit, "inv", INV);
            set(fit, "width", width);
            set(fit, "height", height);
            ObjectNode img = a("url", url, "cornerRadius", 4 * INV);
            img.set("leanFit", fit);
            picture = node("Image", img);
        }
        children.add(node("Group", clip, picture));
        return nodeWith("Group", a("id", get(child, "id")), children);
    }
}
