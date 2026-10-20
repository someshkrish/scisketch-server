package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

import static com.scisketch.render.export.konva.Js.*;
import static com.scisketch.render.export.konva.ShapeTranslator.fmt;
import static com.scisketch.render.export.konva.ShapeTranslator.node;
import static com.scisketch.render.export.konva.ShapeTranslator.nodeWith;

/** Line-like shapes: line / polyline / connector / arrow, the pattern brush and freehand strokes (client {@code ShapeUtils.jsx}). */
final class Lines {
    private Lines() {
    }

    private static double angle(double x1, double y1, double x2, double y2) {
        return (Math.atan2(y2 - y1, x2 - x1) * 180) / Math.PI;
    }

    private static List<Double> points(JsonNode p) {
        List<Double> out = new ArrayList<>();
        if (p != null && p.isArray()) p.forEach(v -> out.add(toNumber(v)));
        return out;
    }

    private static String lower(JsonNode n) {
        return isString(n) ? n.textValue().toLowerCase() : null;
    }

    // ── endpoints (renderEndpoint) ──────────────────────────────────────────────────────────────────────────────────────────────

    private static JsonNode endpoint(String type, double x, double y, double angle, double sizeMultiplier, JsonNode color, JsonNode strokeWidth, JsonNode opacity) {
        double baseSize = 15;
        double size = baseSize * (sizeMultiplier / 100);
        ObjectNode common = obj();
        set(common, "x", x);
        set(common, "y", y);
        set(common, "rotation", angle);
        boolean solid = type.equals("filled") || type.equals("arrow");
        set(common, "fill", solid ? color : (!type.equals("none") ? F.textNode("white") : F.textNode("transparent")));
        set(common, "stroke", color);
        set(common, "strokeWidth", strokeWidth);
        set(common, "opacity", opacity);

        switch (type) {
            case "arrow":
            case "filled": {
                ObjectNode a = copy(common);
                set(a, "sides", 3);
                set(a, "radius", size);
                set(a, "rotation", angle + 90); // point the triangle
                set(a, "offsetY", -size); // pivot exactly on the tip so it never detaches
                return node("RegularPolygon", a);
            }
            case "circle": {
                ObjectNode a = copy(common);
                set(a, "radius", size / 1.5);
                return node("Circle", a);
            }
            case "square": {
                ObjectNode a = copy(common);
                set(a, "width", size);
                set(a, "height", size);
                set(a, "offsetX", size / 2);
                set(a, "offsetY", size / 2);
                return node("Rect", a);
            }
            case "diamond": {
                ObjectNode a = copy(common);
                set(a, "sides", 4);
                set(a, "radius", size);
                return node("RegularPolygon", a);
            }
            case "tee": {
                double halfLen = size * 1.2;
                ObjectNode g = obj();
                set(g, "x", x);
                set(g, "y", y);
                set(g, "rotation", angle);
                set(g, "opacity", opacity);
                ObjectNode line = obj();
                line.set("points", arr(0, -halfLen, 0, halfLen));
                set(line, "stroke", color);
                set(line, "strokeWidth", strokeWidth.isNumber() ? num(strokeWidth.doubleValue() + 2) : UNDEFINED);
                line.put("lineCap", "round");
                return node("Group", g, node("Line", line));
            }
            case "open": {
                ObjectNode g = obj();
                set(g, "x", x);
                set(g, "y", y);
                set(g, "rotation", angle);
                set(g, "opacity", opacity);
                ObjectNode line = obj();
                line.set("points", arr(-size, -size * 0.7, 0, 0, -size, size * 0.7));
                set(line, "stroke", color);
                set(line, "strokeWidth", strokeWidth);
                line.put("lineCap", "round");
                line.put("lineJoin", "round");
                return node("Group", g, node("Line", line));
            }
            case "halfArrow": {
                ObjectNode g = obj();
                set(g, "x", x);
                set(g, "y", y);
                set(g, "rotation", angle);
                set(g, "opacity", opacity);
                ObjectNode line = obj();
                line.set("points", arr(-size * 1.2, -size * 0.7, 0, 0));
                set(line, "stroke", color);
                set(line, "strokeWidth", strokeWidth);
                line.put("lineCap", "round");
                return node("Group", g, node("Line", line));
            }
            default:
                return null;
        }
    }

    // ── line / arrow (KonvaLineComponent) ───────────────────────────────────────────────────────────────────────────────────────

    static JsonNode line(ObjectNode shape, ObjectNode common) {
        JsonNode rawPts = get(shape, "points");
        List<Double> pts = rawPts.isArray() && truthy(rawPts) ? points(rawPts) : List.of(0.0, 0.0, 100.0, 100.0);
        if (pts.size() < 4) return null;

        double startX = pts.get(0);
        double startY = pts.get(1);
        double endX = pts.get(pts.size() - 2);
        double endY = pts.get(pts.size() - 1);

        String lineType = lower(get(shape, "lineType"));
        boolean isCurve = "curve".equals(lineType);
        boolean isElbow = "elbow".equals(lineType);
        boolean isWavy = "wavy".equals(lineType);
        boolean isZigzag = "zigzag".equals(lineType);

        String effect = lower(get(shape, "lineEffect"));
        if (effect == null || effect.isEmpty()) effect = lower(get(shape, "effect"));
        if (effect == null || effect.isEmpty()) effect = "none";
        boolean hasShadow = effect.equals("shadow") || effect.equals("glow") || effect.equals("outline");
        JsonNode strokeColor = or(get(shape, "stroke"), get(common, "stroke"));
        JsonNode shadowColor = or(get(shape, "lineEffectColor"),
                effect.equals("glow") ? strokeColor : (effect.equals("shadow") ? F.textNode("black") : UNDEFINED));
        JsonNode intensity = get(shape, "lineEffectIntensity");
        double shadowBlur = !isNullish(intensity) ? d(intensity) / 5 : (effect.equals("glow") || effect.equals("shadow") ? 10 : 0);
        double shadowOpacity = effect.equals("glow") || effect.equals("shadow") ? 0.6 : 0;

        // the curve is generated first so the arrowheads can follow its real tangent
        List<Double> curvePts = pts;
        if (isCurve && pts.size() == 4) {
            double dx = endX - startX;
            double dy = endY - startY;
            double len = Math.max(Math.sqrt(dx * dx + dy * dy), 1);
            double offset = Math.min(len * 0.2, 50);
            double midX = (startX + endX) / 2;
            double midY = (startY + endY) / 2;
            curvePts = List.of(startX, startY, midX - (dy / len) * offset, midY + (dx / len) * offset, endX, endY);
        }

        double startAngle;
        double endAngle;
        if (isElbow && pts.size() == 4) {
            double cornerX = endX;
            double cornerY = startY;
            startAngle = angle(cornerX, cornerY, startX, startY);
            endAngle = angle(cornerX, cornerY, endX, endY);
        } else {
            // index 2,3 is the next point; for a 6-value curve it is the bezier control point, giving the exact tangent
            double ax = curvePts.size() > 2 ? curvePts.get(2) : endX;
            double ay = curvePts.size() > 3 ? curvePts.get(3) : endY;
            int n = curvePts.size();
            double bx = n - 4 >= 0 ? curvePts.get(n - 4) : startX;
            double by = n - 3 >= 0 ? curvePts.get(n - 3) : startY;
            startAngle = angle(ax, ay, startX, startY);
            endAngle = angle(bx, by, endX, endY);
        }

        // visual centre of the points, for centre-pivot rotation
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < pts.size(); i++) {
            if (i % 2 == 0) {
                minX = Math.min(minX, pts.get(i));
                maxX = Math.max(maxX, pts.get(i));
            } else {
                minY = Math.min(minY, pts.get(i));
                maxY = Math.max(maxY, pts.get(i));
            }
        }
        double midX = (minX + maxX) / 2;
        double midY = (minY + maxY) / 2;

        List<Double> relCurvePts = new ArrayList<>();
        for (int i = 0; i < curvePts.size(); i++) relCurvePts.add(curvePts.get(i) - (i % 2 == 0 ? midX : midY));
        double relStartX = startX - midX;
        double relStartY = startY - midY;
        double relEndX = endX - midX;
        double relEndY = endY - midY;

        JsonNode strokeWidth = get(common, "strokeWidth");
        JsonNode opacity = get(common, "opacity");
        JsonNode dash = get(common, "dash");

        JsonNode outlineElement = null;
        JsonNode lineElement;

        if (effect.equals("outline")) {
            ObjectNode o = obj();
            set(o, "stroke", or(get(shape, "lineEffectColor"), "#bfdbfe"));
            set(o, "strokeWidth", strokeWidth.isNumber()
                    ? num(strokeWidth.doubleValue() + (!isNullish(intensity) ? d(intensity) / 5 : 4)) : UNDEFINED);
            set(o, "opacity", opacity);
            o.put("lineCap", "round");
            o.put("lineJoin", "round");
            if (isElbow && pts.size() == 4) {
                ObjectNode a = copy(o);
                a.set("points", arr(relStartX, relStartY, relEndX, relStartY, relEndX, relEndY));
                set(a, "tension", 0);
                outlineElement = node("Line", a);
            } else {
                ObjectNode a = copy(o);
                a.set("points", arr(relCurvePts));
                set(a, "tension", isCurve ? 0.35 : 0);
                set(a, "dash", dash);
                outlineElement = node("Line", a);
            }
        }

        boolean shadowStroke = hasShadow && !effect.equals("outline");
        if (isElbow && pts.size() == 4) {
            double relCornerX = endX - midX;
            double relCornerY = startY - midY;
            ObjectNode a = obj();
            a.set("points", arr(relStartX, relStartY, relCornerX, relCornerY, relEndX, relEndY));
            set(a, "stroke", strokeColor);
            set(a, "strokeWidth", strokeWidth);
            set(a, "opacity", opacity);
            set(a, "dash", dash);
            set(a, "tension", 0);
            a.put("lineCap", "round");
            a.put("lineJoin", "miter");
            a.put("shadowForStrokeEnabled", shadowStroke);
            set(a, "shadowColor", shadowColor);
            set(a, "shadowBlur", shadowBlur);
            set(a, "shadowOpacity", shadowOpacity);
            lineElement = node("Line", a);
        } else if (isWavy && pts.size() == 4) {
            double len = Math.sqrt(Math.pow(relEndX - relStartX, 2) + Math.pow(relEndY - relStartY, 2));
            int waves = (int) Math.max(2, Math.round(len / 40));
            double amp = d(or(strokeWidth, 2)) * 3;
            StringBuilder dsb = new StringBuilder("M ").append(fmt(relStartX)).append(' ').append(fmt(relStartY));
            for (int i = 0; i < waves; i++) {
                double t1 = (i + 0.25) / waves, t2 = (i + 0.75) / waves, t3 = (i + 1.0) / waves;
                double nx = -(relEndY - relStartY) / len, ny = (relEndX - relStartX) / len;
                double c1x = relStartX + (relEndX - relStartX) * t1 + 1 * amp * nx;
                double c1y = relStartY + (relEndY - relStartY) * t1 + 1 * amp * ny;
                double c2x = relStartX + (relEndX - relStartX) * t2 + -1 * amp * nx;
                double c2y = relStartY + (relEndY - relStartY) * t2 + -1 * amp * ny;
                dsb.append(" C ").append(fmt(c1x)).append(' ').append(fmt(c1y)).append(' ').append(fmt(c2x)).append(' ').append(fmt(c2y))
                        .append(' ').append(fmt(relStartX + (relEndX - relStartX) * t3)).append(' ').append(fmt(relStartY + (relEndY - relStartY) * t3));
            }
            ObjectNode a = obj();
            a.put("data", dsb.toString());
            set(a, "stroke", strokeColor);
            set(a, "strokeWidth", strokeWidth);
            set(a, "opacity", opacity);
            a.put("fill", "none");
            set(a, "dash", dash);
            a.put("shadowForStrokeEnabled", shadowStroke);
            set(a, "shadowColor", shadowColor);
            set(a, "shadowBlur", shadowBlur);
            set(a, "shadowOpacity", shadowOpacity);
            lineElement = node("Path", a);
        } else if (isZigzag && pts.size() == 4) {
            double len = Math.sqrt(Math.pow(relEndX - relStartX, 2) + Math.pow(relEndY - relStartY, 2));
            int zigs = (int) Math.max(2, Math.round(len / 30));
            double amp = d(or(strokeWidth, 2)) * 3;
            List<Double> zig = new ArrayList<>();
            for (int i = 0; i <= zigs; i++) {
                double t = (double) i / zigs;
                double px = relStartX + (relEndX - relStartX) * t;
                double py = relStartY + (relEndY - relStartY) * t;
                double nx = -(relEndY - relStartY) / len, ny = (relEndX - relStartX) / len;
                double sign = i % 2 == 0 ? 1 : -1;
                if (i == 0 || i == zigs) {
                    zig.add(px);
                    zig.add(py);
                } else {
                    zig.add(px + sign * amp * nx);
                    zig.add(py + sign * amp * ny);
                }
            }
            ObjectNode a = obj();
            a.set("points", arr(zig));
            set(a, "stroke", strokeColor);
            set(a, "strokeWidth", strokeWidth);
            set(a, "opacity", opacity);
            set(a, "dash", dash);
            set(a, "tension", 0);
            a.put("lineCap", "round");
            a.put("lineJoin", "round");
            a.put("shadowForStrokeEnabled", shadowStroke);
            set(a, "shadowColor", shadowColor);
            set(a, "shadowBlur", shadowBlur);
            set(a, "shadowOpacity", shadowOpacity);
            lineElement = node("Line", a);
        } else {
            ObjectNode a = obj();
            a.set("points", arr(relCurvePts));
            set(a, "stroke", strokeColor);
            set(a, "strokeWidth", strokeWidth);
            set(a, "opacity", opacity);
            set(a, "dash", dash);
            set(a, "tension", isCurve ? 0.35 : 0);
            a.put("lineCap", "round");
            a.put("lineJoin", "round");
            a.put("shadowForStrokeEnabled", shadowStroke);
            set(a, "shadowColor", shadowColor);
            set(a, "shadowBlur", shadowBlur);
            set(a, "shadowOpacity", shadowOpacity);
            lineElement = node("Line", a);
        }

        ObjectNode g = copy(common);
        set(g, "name", or(get(shape, "type"), "arrow"));
        set(g, "offsetX", midX);
        set(g, "offsetY", midY);
        set(g, "x", or(get(common, "x"), 0));
        set(g, "y", or(get(common, "y"), 0));

        String arrowStart = or(get(shape, "arrowStart"), "none").asText();
        String arrowEnd = or(get(shape, "arrowEnd"), "arrow".equals(get(shape, "type").asText(null)) ? "arrow" : "none").asText();
        double startSize = d(nullish(get(shape, "arrowStartSize"), nullish(get(shape, "pointerWidth"), num(100))));
        double endSize = d(nullish(get(shape, "arrowEndSize"), nullish(get(shape, "pointerLength"), num(100))));
        JsonNode start = endpoint(arrowStart, relStartX, relStartY, startAngle, startSize, strokeColor, strokeWidth, opacity);
        JsonNode end = endpoint(arrowEnd, relEndX, relEndY, endAngle, endSize, strokeColor, strokeWidth, opacity);
        return node("Group", g, outlineElement, lineElement, start, end);
    }

    // ── pattern brush (PatternBrushLineComponent) ───────────────────────────────────────────────────────────────────────────────

    /** Icon stamp positions along a polyline (client {@code computePatternStamps}). Each stamp is {x, y, angle}. */
    static List<double[]> patternStamps(List<Double> pts, double spacing) {
        List<double[]> samples = new ArrayList<>();
        double carry = 0;
        for (int i = 0; i < pts.size() - 2; i += 2) {
            double x1 = pts.get(i);
            double y1 = pts.get(i + 1);
            double dx = pts.get(i + 2) - x1;
            double dy = pts.get(i + 3) - y1;
            double len = Math.hypot(dx, dy);
            if (len == 0) continue;
            double dist = carry == 0 ? 0 : spacing - carry;
            double ang = (Math.atan2(dy, dx) * 180) / Math.PI;
            while (dist <= len) {
                double t = dist / len;
                samples.add(new double[]{x1 + dx * t, y1 + dy * t, ang});
                dist += spacing;
            }
            carry = (len + carry) % spacing;
        }
        if (samples.isEmpty()) samples.add(new double[]{pts.get(0), pts.get(1), 0});
        return samples;
    }

    static JsonNode patternLine(ObjectNode shape, ObjectNode common) {
        JsonNode raw = get(shape, "points");
        List<Double> pts = points(raw);
        if (!raw.isArray() || pts.size() < 4) return null;

        JsonNode iconUrl = get(shape, "iconUrl");
        boolean hasIcon = isString(iconUrl) && !iconUrl.textValue().isEmpty();
        double spacing = Math.max(8, finiteOr(get(shape, "spacing"), 30) == 0 ? 30 : finiteOr(get(shape, "spacing"), 30));
        double iconWidth = Math.max(8, truthy(get(shape, "iconWidth")) ? finiteOr(get(shape, "iconWidth"), 30) : 30);
        double iconHeight = Math.max(8, truthy(get(shape, "iconHeight")) ? finiteOr(get(shape, "iconHeight"), 30) : 30);

        ObjectNode hit = obj();
        hit.set("points", raw);
        set(hit, "stroke", or(get(shape, "stroke"), "rgba(35,35,35,0.2)"));
        set(hit, "strokeWidth", Math.max(6, d(or(get(shape, "strokeWidth"), 2)) * 2));
        set(hit, "opacity", hasIcon ? num(0) : nullish(get(common, "opacity"), 1));
        hit.put("lineCap", "round");
        hit.put("lineJoin", "round");
        set(hit, "tension", nullish(get(shape, "tension"), 0.5));

        List<JsonNode> children = new ArrayList<>();
        children.add(node("Line", hit));
        if (hasIcon) {
            for (double[] stamp : patternStamps(pts, spacing)) {
                ObjectNode img = obj();
                img.set("url", iconUrl);
                set(img, "x", stamp[0]);
                set(img, "y", stamp[1]);
                set(img, "width", iconWidth);
                set(img, "height", iconHeight);
                set(img, "offsetX", iconWidth / 2);
                set(img, "offsetY", iconHeight / 2);
                set(img, "rotation", stamp[2]);
                img.put("listening", false);
                children.add(node("Image", img));
            }
        }
        return nodeWith("Group", copy(common), children);
    }

    // ── freehand / pencil ───────────────────────────────────────────────────────────────────────────────────────────────────────

    private static List<Double> offsetPoints(List<Double> pts, double offset) {
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < pts.size() - 2; i += 2) {
            double x1 = pts.get(i), y1 = pts.get(i + 1), x2 = pts.get(i + 2), y2 = pts.get(i + 3);
            double dx = x2 - x1, dy = y2 - y1;
            double len = Math.sqrt(dx * dx + dy * dy);
            double nx = -dy / len * offset;
            double ny = dx / len * offset;
            out.add(x1 + nx);
            out.add(y1 + ny);
            if (i == pts.size() - 4) {
                out.add(x2 + nx);
                out.add(y2 + ny);
            }
        }
        return out;
    }

    private static ObjectNode strokeLine(ObjectNode shape, List<Double> pts) {
        ObjectNode a = obj();
        a.set("points", arr(pts));
        set(a, "tension", 0.4);
        a.put("lineCap", "round");
        a.put("lineJoin", "round");
        set(a, "stroke", or(get(shape, "stroke"), "#232323"));
        set(a, "strokeWidth", or(get(shape, "strokeWidth"), 3));
        return a;
    }

    static JsonNode freehand(ObjectNode shape, ObjectNode common) {
        JsonNode raw = get(shape, "points");
        List<Double> pts = raw.isArray() && truthy(raw) ? points(raw) : new ArrayList<>();
        if (pts.size() < 4) return null;
        String style = or(get(shape, "lineStyle"), "single").asText();
        double offsetDistance = 3;

        if (style.equals("double")) {
            return node("Group", copy(common), node("Line", strokeLine(shape, pts)), node("Line", strokeLine(shape, offsetPoints(pts, offsetDistance))));
        }
        if (style.equals("multiple")) {
            return node("Group", copy(common),
                    node("Line", strokeLine(shape, offsetPoints(pts, -offsetDistance))),
                    node("Line", strokeLine(shape, pts)),
                    node("Line", strokeLine(shape, offsetPoints(pts, offsetDistance))));
        }
        // single, and the default for any other value
        ObjectNode a = copy(common);
        assign(a, strokeLine(shape, pts));
        a.remove("fill");
        return node("Line", a);
    }
}
