package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.scisketch.render.export.konva.Js.*;

/**
 * Port of the editor's shape renderer ({@code KonvaShapeRenderer.render} and its helper components in the client's
 * {@code utils/ShapeUtils.jsx}): one scene-graph shape in, the Konva node(s) the editor would draw out, as Konva JSON
 * ({@code {className, attrs, children}}).
 *
 * <p>Kept as a line-by-line transcription on purpose, so a change to the editor's drawing is easy to carry over. Anything the
 * editor does at runtime that JSON cannot hold is left to the lean page, marked on the node: {@code leanFilters} (names of image
 * filters), {@code leanCache} (cache settings used for inner shadows and images) and {@code leanFitText} (a text background that
 * is sized from the measured text). Pictures travel as a data URL in {@code attrs.url}.</p>
 */
final class ShapeTranslator {

    /** Types that get a generic inner shadow (cache + filter), the editor's {@code INNER_SHADOW_WRAPPABLE_TYPES}. */
    private static final Set<String> INNER_SHADOW_WRAPPABLE = Set.of(
            "polygon", "regularPolygon", "path", "star", "wedge", "ring", "arc",
            "triangle", "pentagon", "hexagon",
            "bioCell", "bioMitochondria", "bioProtein", "bioRibosome", "bioPath", "bioDNA",
            "bioChromosome", "bioNeuron", "bioVirus", "bioAntibody", "bioEnzyme",
            "bioAnimalCell", "bioPlantCell", "bioBasePair", "bioProteinChain",
            "diamond", "parallelogram", "trapezoid", "heart", "cloud", "cross", "arrowShape",
            "database", "document", "delay", "flowOr", "storedData");

    private ShapeTranslator() {
    }

    // ── Konva JSON helpers ──────────────────────────────────────────────────────────────────────────────────────────────────────

    static ObjectNode node(String className, ObjectNode attrs, JsonNode... children) {
        ObjectNode n = obj();
        n.put("className", className);
        n.set("attrs", attrs);
        if (children != null && children.length > 0) {
            ArrayNode c = F.arrayNode();
            for (JsonNode child : children) if (child != null) c.add(child);
            n.set("children", c);
        }
        return n;
    }

    static ObjectNode nodeWith(String className, ObjectNode attrs, List<JsonNode> children) {
        ObjectNode n = obj();
        n.put("className", className);
        n.set("attrs", attrs);
        ArrayNode c = F.arrayNode();
        for (JsonNode child : children) if (child != null) c.add(child);
        n.set("children", c);
        return n;
    }

    /** JS number to text as in a template literal, without exponent notation (Konva's path parser has none). */
    static String fmt(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    private static double n(JsonNode node, double dflt) {
        return d(or(node, dflt));
    }

    // ── flatten + common props (client sceneGraphToRenderTree, RenderShape) ─────────────────────────────────────────────────────

    /** {@code { id, type, x, y, rotation, scaleX, scaleY, ...properties, locked }} of a scene-graph node (the editor's "shape"). */
    static ObjectNode flatten(JsonNode sceneNode, boolean effectiveLocked) {
        ObjectNode shape = obj();
        JsonNode transform = get(sceneNode, "transform");
        shape.set("id", get(sceneNode, "id"));
        shape.set("type", get(sceneNode, "type"));
        set(shape, "x", or(get(transform, "x"), 0));
        set(shape, "y", or(get(transform, "y"), 0));
        set(shape, "rotation", or(get(transform, "rotation"), 0));
        set(shape, "scaleX", or(get(transform, "scaleX"), 1));
        set(shape, "scaleY", or(get(transform, "scaleY"), 1));
        JsonNode props = get(sceneNode, "properties");
        if (props.isObject()) assign(shape, (ObjectNode) props);
        shape.put("locked", effectiveLocked);
        return shape;
    }

    /** The props RenderShape builds for every shape (everything but the handlers, which a render never uses). */
    static ObjectNode commonProps(ObjectNode shape, boolean inGroup) {
        ObjectNode c = obj();
        c.set("id", get(shape, "id"));
        c.put("name", "selectable");
        JsonNode objectName = get(shape, "name");
        if (!isUndefined(objectName)) c.set("objectName", objectName);
        shape.fields().forEachRemaining(e -> {
            if (!e.getKey().equals("name") && !e.getKey().equals("fill")) set(c, e.getKey(), e.getValue());
        });
        if (isString(get(shape, "fill"))) c.set("fill", get(shape, "fill"));
        c.put("draggable", !truthy(get(shape, "locked")) && !inGroup);
        c.put("shadowForStrokeEnabled", false);
        return c;
    }

    // ── KonvaShapeRenderer.render ───────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * @return the Konva node for the shape, or {@code null} where the editor draws nothing (unknown types, bad geometry)
     */
    static JsonNode render(ObjectNode shape, ObjectNode customCommon) {
        // Normalize dash: a number becomes [n, n], arrays are kept
        JsonNode normalizedDash = UNDEFINED;
        JsonNode dash = get(shape, "dash");
        if (truthy(dash)) {
            if (dash.isArray()) normalizedDash = dash;
            else if (dash.isNumber()) normalizedDash = arr(dash.doubleValue(), dash.doubleValue());
        }

        ObjectNode editing = obj();
        set(editing, "opacity", nullish(get(shape, "opacity"), 1));
        set(editing, "stroke", get(shape, "stroke"));
        JsonNode sw = get(shape, "strokeWidth");
        set(editing, "strokeWidth", (!isNullish(sw) && !Double.isNaN(toNumber(sw))) ? num(toNumber(sw)) : UNDEFINED);
        set(editing, "dash", normalizedDash);
        set(editing, "scaleX", nullish(get(shape, "scaleX"), nullish(get(shape, "scale"), num(1))));
        set(editing, "scaleY", nullish(get(shape, "scaleY"), nullish(get(shape, "scale"), num(1))));
        editing.put("strokeScaleEnabled", false);
        set(editing, "globalCompositeOperation", or(get(shape, "blendMode"), "source-over"));

        JsonNode glow = get(shape, "glowEffect");
        if (truthy(get(glow, "enabled"))) {
            set(editing, "shadowColor", or(get(glow, "color"), "#4f9eff"));
            set(editing, "shadowBlur", or(get(glow, "blur"), 10));
            set(editing, "shadowOffsetX", 0);
            set(editing, "shadowOffsetY", 0);
            set(editing, "shadowOpacity", nullish(get(glow, "opacity"), 0.6));
        }
        JsonNode drop = get(shape, "dropShadow");
        if (truthy(get(drop, "enabled"))) {
            set(editing, "shadowColor", or(get(drop, "color"), "black"));
            set(editing, "shadowBlur", or(get(drop, "blur"), 0));
            set(editing, "shadowOffsetX", or(get(drop, "x"), 0));
            set(editing, "shadowOffsetY", or(get(drop, "y"), 0));
            set(editing, "shadowOpacity", nullish(get(drop, "opacity"), 0.5));
        }

        ObjectNode fillProps = Gradients.konvaProps(shape);
        ObjectNode common = assign(assign(copy(customCommon), editing), fillProps);

        String type = get(shape, "type").asText("");
        JsonNode rendered = switch (type) {
            case "rect", "rectangle" -> rect(shape, common, fillProps);
            case "circle" -> circle(shape, common, fillProps);
            case "text", "label" -> text(shape, common);
            case "image", "img", "sprite" -> image(shape, common);
            case "line", "polyline", "connector", "arrow" -> Lines.line(shape, common);
            case "pattern-line" -> Lines.patternLine(shape, common);
            case "regularPolygon", "triangle", "pentagon", "hexagon" -> {
                ObjectNode a = copy(common);
                set(a, "sides", or(get(shape, "sides"), 3));
                set(a, "radius", or(get(shape, "radius"), 50));
                yield node("RegularPolygon", a);
            }
            case "star" -> {
                ObjectNode a = copy(common);
                set(a, "numPoints", or(get(shape, "numPoints"), 5));
                set(a, "innerRadius", or(get(shape, "innerRadius"), 20));
                set(a, "outerRadius", or(get(shape, "outerRadius"), 50));
                yield node("Star", a);
            }
            case "wedge" -> {
                ObjectNode a = copy(common);
                set(a, "radius", or(get(shape, "radius"), 50));
                set(a, "angle", or(get(shape, "angle"), 60));
                yield node("Wedge", a);
            }
            case "ring" -> {
                ObjectNode a = copy(common);
                set(a, "innerRadius", or(get(shape, "innerRadius"), 30));
                set(a, "outerRadius", or(get(shape, "outerRadius"), 50));
                yield node("Ring", a);
            }
            case "arc" -> {
                ObjectNode a = copy(common);
                set(a, "innerRadius", or(get(shape, "innerRadius"), 30));
                set(a, "outerRadius", or(get(shape, "outerRadius"), 50));
                set(a, "angle", or(get(shape, "angle"), 60));
                yield node("Arc", a);
            }
            case "path", "bioPath" -> {
                ObjectNode a = copy(common);
                set(a, "data", or(or(get(shape, "pathData"), get(shape, "data")), ""));
                yield node("Path", a);
            }
            case "freehand", "pencil" -> Lines.freehand(shape, common);
            default -> Diagrams.render(type, shape, common, fillProps);
        };
        if (rendered == null) return null;

        // Inner shadow on every other filled type: cache the node and run the filter (the editor's InnerShadowWrapper)
        JsonNode inner = get(shape, "innerShadow");
        if (truthy(get(inner, "enabled")) && INNER_SHADOW_WRAPPABLE.contains(type)) {
            ObjectNode attrs = (ObjectNode) rendered.get("attrs");
            double pad = Math.max(Math.abs(n(get(inner, "x"), 0)), Math.abs(n(get(inner, "y"), 0))) + n(get(inner, "blur"), 0) + 20;
            markCache(attrs, pad, "InnerShadow");
            applyInnerShadowAttrs(attrs, inner);
        }
        return rendered;
    }

    private static void applyInnerShadowAttrs(ObjectNode attrs, JsonNode inner) {
        set(attrs, "innerShadowColor", or(get(inner, "color"), "#000000"));
        set(attrs, "innerShadowBlur", or(get(inner, "blur"), 0));
        set(attrs, "innerShadowOffsetX", or(get(inner, "x"), 0));
        set(attrs, "innerShadowOffsetY", or(get(inner, "y"), 0));
        set(attrs, "innerShadowOpacity", or(get(inner, "opacity"), 0));
    }

    /** Mark a node for the lean page to cache (pixelRatio 2) and filter, like the editor's effect hooks. */
    static void markCache(ObjectNode attrs, double padding, String... filters) {
        ObjectNode cache = obj();
        set(cache, "pixelRatio", 2);
        set(cache, "padding", padding);
        attrs.set("leanCache", cache);
        if (filters != null && filters.length > 0) {
            ArrayNode f = F.arrayNode();
            for (String name : filters) f.add(name);
            attrs.set("leanFilters", f);
        }
    }

    // ── rect / circle (KonvaRectComponent, KonvaCircleComponent) ────────────────────────────────────────────────────────────────

    private static void effectCache(ObjectNode attrs, JsonNode shapeProps) {
        JsonNode ds = get(shapeProps, "dropShadow");
        JsonNode is = get(shapeProps, "innerShadow");
        JsonNode glow = get(shapeProps, "glowEffect");
        boolean hasShadow = truthy(get(ds, "enabled"));
        boolean hasInner = truthy(get(is, "enabled"));
        boolean hasGlow = truthy(get(glow, "enabled"));
        if (!(hasShadow || hasInner || hasGlow)) return;
        double pad = Math.max(Math.max(Math.abs(n(get(ds, "x"), 0)), Math.abs(n(get(ds, "y"), 0))),
                Math.max(Math.abs(n(get(is, "x"), 0)), Math.abs(n(get(is, "y"), 0))))
                + Math.max(Math.max(n(get(ds, "blur"), 0), n(get(is, "blur"), 0)), n(get(glow, "blur"), 0)) + 20;
        if (hasInner) markCache(attrs, pad, "InnerShadow");
        else markCache(attrs, pad);
    }

    private static void innerShadowAttrs(ObjectNode attrs, JsonNode shapeProps) {
        JsonNode is = get(shapeProps, "innerShadow");
        set(attrs, "innerShadowColor", or(get(is, "color"), "#000000"));
        set(attrs, "innerShadowBlur", or(get(is, "blur"), 0));
        set(attrs, "innerShadowOffsetX", or(get(is, "x"), 0));
        set(attrs, "innerShadowOffsetY", or(get(is, "y"), 0));
        set(attrs, "innerShadowOpacity", or(get(is, "opacity"), 0));
    }

    private static JsonNode rect(ObjectNode shape, ObjectNode common, ObjectNode fillProps) {
        ObjectNode r = copy(common);
        String position = get(shape, "strokePosition").asText("");
        JsonNode sw = get(shape, "strokeWidth");
        if (position.equals("inside") && truthy(sw)) {
            double w = d(sw);
            set(r, "width", Math.max(1, d(or(get(r, "width"), or(get(shape, "width"), 0))) - w));
            set(r, "height", Math.max(1, d(or(get(r, "height"), or(get(shape, "height"), 0))) - w));
            set(r, "offsetX", -(w / 2));
            set(r, "offsetY", -(w / 2));
        } else if (position.equals("outside") && truthy(sw)) {
            double w = d(sw);
            set(r, "width", d(or(get(r, "width"), or(get(shape, "width"), 0))) + w);
            set(r, "height", d(or(get(r, "height"), or(get(shape, "height"), 0))) + w);
            set(r, "offsetX", w / 2);
            set(r, "offsetY", w / 2);
        }
        set(r, "cornerRadius", or(get(shape, "cornerRadius"), 0));
        assign(r, fillProps);
        innerShadowAttrs(r, shape);
        effectCache(r, shape);
        return node("Rect", r);
    }

    private static JsonNode circle(ObjectNode shape, ObjectNode common, ObjectNode fillProps) {
        double radius = toNumber(get(shape, "radius"));
        if (!isFinite(radius)) return null;
        ObjectNode r = copy(common);
        double rad = radius;
        String position = get(shape, "strokePosition").asText("");
        JsonNode sw = get(shape, "strokeWidth");
        if (position.equals("inside") && truthy(sw)) rad = Math.max(1, rad - d(sw) / 2);
        else if (position.equals("outside") && truthy(sw)) rad = rad + d(sw) / 2;
        set(r, "radius", rad);
        assign(r, fillProps);
        innerShadowAttrs(r, shape);
        effectCache(r, shape);
        return node("Circle", r);
    }

    // ── text ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private static String repeat(int count) {
        return " ".repeat(Math.max(0, count));
    }

    private static JsonNode text(ObjectNode shape, ObjectNode common) {
        String textValue = isString(get(shape, "text")) ? get(shape, "text").textValue() : "";
        JsonNode listStyle = get(shape, "listStyle");
        if (truthy(listStyle) && !textValue.isEmpty()) {
            String[] lines = textValue.split("\n", -1);
            String indentStr = repeat((int) (d(or(get(shape, "indent"), 0)) * 4));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) sb.append('\n');
                String style = listStyle.asText("");
                if (style.equals("bullet")) sb.append(indentStr).append("• ").append(lines[i]);
                else if (style.equals("number")) sb.append(indentStr).append(i + 1).append(". ").append(lines[i]);
                else sb.append(indentStr).append(lines[i]);
            }
            textValue = sb.toString();
        } else if (d(get(shape, "indent")) > 0) {
            String[] lines = textValue.split("\n", -1);
            String indentStr = repeat((int) (d(or(get(shape, "indent"), 0)) * 4));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) sb.append('\n');
                sb.append(indentStr).append(lines[i]);
            }
            textValue = sb.toString();
        }

        double fontSize = finiteOr(get(shape, "fontSize"), 16);
        JsonNode fill = isString(get(shape, "fill")) ? get(shape, "fill") : F.textNode(Gradients.FALLBACK_FILL);
        JsonNode explicitWidth = (truthy(get(shape, "width")) && d(get(shape, "width")) > 0) ? num(d(get(shape, "width"))) : UNDEFINED;

        ObjectNode shadow = obj();
        JsonNode ts = get(shape, "textShadow");
        if (truthy(get(ts, "enabled"))) {
            set(shadow, "shadowColor", or(get(ts, "color"), "black"));
            set(shadow, "shadowBlur", 4);
            set(shadow, "shadowOffsetX", or(get(ts, "x"), 2));
            set(shadow, "shadowOffsetY", or(get(ts, "y"), 2));
            set(shadow, "shadowOpacity", 0.8);
        }

        JsonNode curve = get(shape, "curve");
        JsonNode curveAmount = get(shape, "curveAmount");
        boolean curveAmountIsZero = curveAmount.isNumber() && curveAmount.doubleValue() == 0;
        JsonNode bgFill = get(shape, "bgFill");
        boolean hasBg = truthy(bgFill) && !"transparent".equals(bgFill.asText(null));

        if (truthy(curve) && !"None".equals(curve.asText(null)) && !curveAmountIsZero) {
            double curveWidth = d(or(explicitWidth, 200));
            double curveHeight = fontSize * 2;
            String pathData = textPathData(shape, curveWidth, curveHeight);
            double pad = d(or(get(shape, "bgPadding"), 0));

            ObjectNode tp = obj();
            set(tp, "text", textValue);
            set(tp, "fontFamily", or(get(shape, "fontFamily"), "Arial"));
            set(tp, "fontSize", fontSize);
            set(tp, "fill", fill);
            set(tp, "align", or(get(shape, "align"), "left"));
            set(tp, "fontStyle", get(shape, "fontStyle"));
            set(tp, "textDecoration", get(shape, "textDecoration"));
            set(tp, "letterSpacing", or(get(shape, "letterSpacing"), 0));
            set(tp, "data", pathData);
            assign(tp, shadow);
            ObjectNode textPath = node("TextPath", tp);

            ObjectNode group = copy(common);
            if (hasBg) {
                ObjectNode bg = obj();
                set(bg, "x", -pad);
                set(bg, "y", -pad);
                set(bg, "width", curveWidth + pad * 2);
                set(bg, "height", curveHeight + pad * 2);
                set(bg, "fill", bgFill);
                set(bg, "cornerRadius", or(get(shape, "bgCornerRadius"), 0));
                JsonNode bgStroke = get(shape, "bgStroke");
                set(bg, "stroke", (truthy(bgStroke) && !"transparent".equals(bgStroke.asText(null))) ? bgStroke : UNDEFINED);
                set(bg, "strokeWidth", or(get(shape, "bgStrokeWidth"), 0));
                return node("Group", group, node("Rect", bg), textPath);
            }
            return node("Group", group, textPath);
        }

        ObjectNode t = obj();
        set(t, "text", textValue);
        set(t, "fontFamily", or(get(shape, "fontFamily"), "Arial"));
        set(t, "fontSize", fontSize);
        set(t, "fill", fill);
        set(t, "width", explicitWidth);
        set(t, "align", or(get(shape, "align"), "left"));
        set(t, "verticalAlign", or(get(shape, "vAlign"), "top"));
        set(t, "fontStyle", get(shape, "fontStyle"));
        set(t, "textDecoration", get(shape, "textDecoration"));
        set(t, "letterSpacing", or(get(shape, "letterSpacing"), 0));
        set(t, "lineHeight", or(get(shape, "lineSpacing"), 1));
        assign(t, shadow);

        if (hasBg) {
            // KonvaTextWithBg: a Group holding a background Rect sized from the measured text, and the Text
            double pad = d(or(get(shape, "bgPadding"), 0));
            double initialWidth = d(or(explicitWidth, 200));
            ObjectNode bg = obj();
            set(bg, "x", -pad);
            set(bg, "y", -pad);
            set(bg, "width", initialWidth + pad * 2);
            set(bg, "height", fontSize * 1.5 + pad * 2);
            set(bg, "fill", bgFill);
            set(bg, "cornerRadius", or(get(shape, "bgCornerRadius"), 0));
            JsonNode bgStroke = get(shape, "bgStroke");
            set(bg, "stroke", !"transparent".equals(bgStroke.asText(null)) ? bgStroke : UNDEFINED);
            set(bg, "strokeWidth", or(get(shape, "bgStrokeWidth"), 0));
            set(bg, "leanFitText", pad); // the lean page sets the rect to the measured text size (+ this padding on each side)
            return node("Group", copy(common), node("Rect", bg), node("Text", t));
        }

        ObjectNode a = copy(common);
        assign(a, t);
        return node("Text", a);
    }

    private static String textPathData(ObjectNode shape, double width, double height) {
        double amount = d(or(get(shape, "curveAmount"), 0));
        if (amount == 0) return "";
        double w = width == 0 ? 200 : width;
        double h = height == 0 ? 50 : height;
        double strength = (amount / 100) * (h * 2);
        double flip = truthy(get(shape, "curveFlip")) ? -1 : 1;
        String curve = get(shape, "curve").asText("");
        switch (curve) {
            case "Circular", "Arc":
                return "M 0 " + fmt(h / 2) + " Q " + fmt(w / 2) + " " + fmt((h / 2) - strength * flip) + " " + fmt(w) + " " + fmt(h / 2);
            case "Wave":
                return "M 0 " + fmt(h / 2) + " C " + fmt(w / 4) + " " + fmt((h / 2) - strength * flip) + ", " + fmt(w * 0.75) + " " + fmt((h / 2) + strength * flip) + ", " + fmt(w) + " " + fmt(h / 2);
            case "S-Curve":
                return "M 0 " + fmt(h / 2) + " C " + fmt(w * 0.25) + " " + fmt((h / 2) + strength * flip) + ", " + fmt(w * 0.75) + " " + fmt((h / 2) - strength * flip) + ", " + fmt(w) + " " + fmt(h / 2);
            case "Circle": {
                double r = w / (2 * Math.PI);
                double cx = w / 2;
                double cy = h / 2 + r * flip;
                String sweep = flip > 0 ? "1" : "0";
                return "M " + fmt(cx - r) + " " + fmt(cy) + " a " + fmt(r) + " " + fmt(r) + " 0 1 " + sweep + " " + fmt(r * 2) + " 0 a " + fmt(r) + " " + fmt(r) + " 0 1 " + sweep + " " + fmt(-r * 2) + " 0";
            }
            default:
                return "";
        }
    }

    // ── image (KonvaImageComponent) ─────────────────────────────────────────────────────────────────────────────────────────────

    private static JsonNode image(ObjectNode shape, ObjectNode common) {
        ObjectNode a = copy(common);
        List<String> filters = new ArrayList<>();
        JsonNode sat = get(shape, "saturation");
        JsonNode hue = get(shape, "hue");
        JsonNode lum = get(shape, "luminance");
        boolean hasHsl = (!isUndefined(sat) && d(sat) != 100) || (!isUndefined(hue) && d(hue) != 0) || (!isUndefined(lum) && d(lum) != 0);
        if (hasHsl) filters.add("HSL");
        JsonNode blur = get(shape, "blur");
        if (!isUndefined(blur) && d(blur) > 0) filters.add("Blur");
        JsonNode brightness = get(shape, "brightness");
        if (!isUndefined(brightness) && d(brightness) != 0) filters.add("Brighten");
        JsonNode contrast = get(shape, "contrast");
        if (!isUndefined(contrast) && d(contrast) != 0) filters.add("Contrast");
        if (truthy(get(shape, "grayscale"))) filters.add("Grayscale");
        if (truthy(get(shape, "invert"))) filters.add("Invert");
        JsonNode enhance = get(shape, "enhance");
        if (!isUndefined(enhance) && d(enhance) != 0) filters.add("Enhance");
        if (truthy(get(shape, "colorOverlay"))) filters.add("Tint");

        set(a, "fill", isString(get(shape, "fill")) ? get(shape, "fill") : UNDEFINED);
        set(a, "width", get(shape, "width"));
        set(a, "height", get(shape, "height"));
        set(a, "crop", get(shape, "crop"));
        set(a, "saturation", !isUndefined(sat) ? num((d(sat) - 100) / 100) : num(0));
        set(a, "hue", or(hue, 0));
        set(a, "luminance", !isUndefined(lum) ? num(d(lum) / 100) : num(0));
        set(a, "blurRadius", or(blur, 0));
        set(a, "brightness", !isUndefined(brightness) ? num(d(brightness) / 100) : num(0));
        set(a, "contrast", or(contrast, 0));
        set(a, "enhance", !isUndefined(enhance) ? num(d(enhance) / 100) : num(0));
        double glow = d(or(get(shape, "glow"), 0));
        set(a, "shadowBlur", glow * 0.6);
        set(a, "shadowColor", glow > 0 ? or(or(get(shape, "glowColor"), get(shape, "colorOverlay")), "white") : UNDEFINED);
        set(a, "shadowOpacity", glow > 0 ? 1 : 0);
        set(a, "colorOverlay", get(shape, "colorOverlay"));

        // the editor caches every image at 2x (padding leaves room for a glow) and filters the cached bitmap
        markCache(a, glow + d(or(get(shape, "blur"), 0)) + 20, filters.toArray(new String[0]));
        if (filters.isEmpty()) a.remove("leanFilters");
        return node("Image", a);
    }
}
