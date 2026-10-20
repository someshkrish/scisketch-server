package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

import static com.scisketch.render.export.konva.Js.*;
import static com.scisketch.render.export.konva.ShapeTranslator.fmt;
import static com.scisketch.render.export.konva.ShapeTranslator.node;
import static com.scisketch.render.export.konva.ShapeTranslator.nodeWith;

/**
 * The compound diagram and biology shapes of the editor's {@code KonvaShapeRenderer}: each is a plain Group of a few primitives
 * positioned around the node's own origin. Geometry is a direct transcription of the client's {@code ShapeUtils.jsx}.
 */
final class Diagrams {
    private Diagrams() {
    }

    private static double n(ObjectNode shape, String key, double dflt) {
        return d(or(get(shape, key), dflt));
    }

    private static JsonNode strokeOf(ObjectNode shape, String fallback) {
        return or(get(shape, "stroke"), fallback);
    }

    private static JsonNode sw(ObjectNode shape) {
        return or(get(shape, "strokeWidth"), 2);
    }

    private static JsonNode opacity(ObjectNode shape) {
        return or(get(shape, "opacity"), 1);
    }

    /** {@code bodyFillProps(fallback)}: the gradient props when a fillConfig is set, else a plain fill. */
    private static ObjectNode bodyFill(ObjectNode shape, ObjectNode fillProps, String fallback) {
        if (truthy(get(shape, "fillConfig"))) return copy(fillProps);
        ObjectNode f = obj();
        set(f, "fill", or(get(shape, "fill"), fallback));
        return f;
    }

    private static ObjectNode filledPath(String data, ObjectNode shape, ObjectNode fillProps, String fillFallback, String strokeFallback) {
        ObjectNode a = obj();
        a.put("data", data);
        assign(a, bodyFill(shape, fillProps, fillFallback));
        set(a, "stroke", strokeOf(shape, strokeFallback));
        set(a, "strokeWidth", sw(shape));
        set(a, "opacity", opacity(shape));
        return a;
    }

    private static ObjectNode filledCircle(double x, double y, double radius, ObjectNode shape, ObjectNode fillProps, String fillFallback, String strokeFallback, boolean positioned) {
        ObjectNode a = obj();
        if (positioned) {
            set(a, "x", x);
            set(a, "y", y);
        }
        set(a, "radius", radius);
        assign(a, bodyFill(shape, fillProps, fillFallback));
        set(a, "stroke", strokeOf(shape, strokeFallback));
        set(a, "strokeWidth", sw(shape));
        set(a, "opacity", opacity(shape));
        return a;
    }

    private static ObjectNode plain(String data, String fill, JsonNode stroke, double strokeWidth, double opacity) {
        ObjectNode a = obj();
        a.put("data", data);
        a.put("fill", fill);
        set(a, "stroke", stroke);
        set(a, "strokeWidth", strokeWidth);
        set(a, "opacity", opacity);
        return a;
    }

    private static ObjectNode line(double[] points, JsonNode stroke, double strokeWidth) {
        ObjectNode a = obj();
        a.set("points", arr(points));
        set(a, "stroke", stroke);
        set(a, "strokeWidth", strokeWidth);
        return a;
    }

    private static ObjectNode group(ObjectNode common, JsonNode... children) {
        return node("Group", copy(common), children);
    }

    /** @return the node, or null when the type is not one the editor draws (it draws nothing for those) */
    static JsonNode render(String type, ObjectNode shape, ObjectNode common, ObjectNode fillProps) {
        switch (type) {
            // ── biology ───────────────────────────────────────────────────────────────────────────────────────────────────────
            case "bioCell": {
                double w = n(shape, "width", 140), h = n(shape, "height", 100);
                double nrx = w * d(or(get(shape, "nucleusRx"), 0.3)), nry = h * d(or(get(shape, "nucleusRy"), 0.3));
                ObjectNode nucleus = obj();
                nucleus.put("data", "M " + fmt(-nrx) + " 0 a " + fmt(nrx) + " " + fmt(nry) + " 0 1 1 " + fmt(nrx * 2) + " 0 a " + fmt(nrx) + " " + fmt(nry) + " 0 1 1 " + fmt(-nrx * 2) + " 0");
                set(nucleus, "fill", or(get(shape, "nucleusFill"), "#8080c8"));
                set(nucleus, "opacity", 0.5);
                return group(common,
                        node("Path", filledPath("M " + fmt(-w / 2) + " 0 a " + fmt(w / 2) + " " + fmt(h / 2) + " 0 1 1 " + fmt(w) + " 0 a " + fmt(w / 2) + " " + fmt(h / 2) + " 0 1 1 " + fmt(-w) + " 0", shape, fillProps, "#c8c8e8", "#a0a0c8")),
                        node("Path", nucleus));
            }
            case "bioMitochondria": {
                double w = n(shape, "width", 130), h = n(shape, "height", 70);
                double rx = w / 2, ry = h / 2;
                List<JsonNode> kids = new ArrayList<>();
                kids.add(node("Path", filledPath("M " + fmt(-rx) + " 0 a " + fmt(rx) + " " + fmt(ry) + " 0 1 1 " + fmt(rx * 2) + " 0 a " + fmt(rx) + " " + fmt(ry) + " 0 1 1 " + fmt(-rx * 2) + " 0", shape, fillProps, "#c8c8e8", "#a0a0c8")));
                for (double cx : new double[]{-rx * 0.3, 0, rx * 0.3}) {
                    ObjectNode fold = obj();
                    fold.put("data", "M " + fmt(cx) + " " + fmt(-ry * 0.6) + " Q " + fmt(cx + rx * 0.2) + " 0 " + fmt(cx) + " " + fmt(ry * 0.6));
                    fold.put("fill", "none");
                    set(fold, "stroke", strokeOf(shape, "#a0a0c8"));
                    set(fold, "strokeWidth", d(sw(shape)) * 0.7);
                    set(fold, "opacity", 0.6);
                    kids.add(node("Path", fold));
                }
                return nodeWith("Group", copy(common), kids);
            }
            case "bioProtein": {
                double w = n(shape, "width", 100), h = n(shape, "height", 80);
                String data = "M " + fmt(-w / 2) + " 0 Q " + fmt(-w * 0.4) + " " + fmt(-h * 0.5) + " 0 " + fmt(-h * 0.25) + " Q " + fmt(w * 0.4) + " 0 " + fmt(w / 2) + " " + fmt(-h * 0.25)
                        + " Q " + fmt(w * 0.6) + " " + fmt(h * 0.5) + " " + fmt(w * 0.3) + " " + fmt(h / 2) + " Q 0 " + fmt(h * 0.3) + " " + fmt(-w * 0.4) + " " + fmt(h / 2)
                        + " Q " + fmt(-w * 0.6) + " " + fmt(h * 0.2) + " " + fmt(-w / 2) + " 0 Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "bioRibosome": {
                double w = n(shape, "width", 80), h = n(shape, "height", 70);
                double r1 = Math.min(w, h) * 0.35, r2 = r1 * 0.65;
                return group(common,
                        node("Circle", filledCircle(-r2 * 0.3, r2 * 0.2, r1, shape, fillProps, "#c8c8e8", "#a0a0c8", true)),
                        node("Circle", filledCircle(r1 * 0.5, -r1 * 0.4, r2, shape, fillProps, "#c8c8e8", "#a0a0c8", true)));
            }
            case "bioDNA": {
                double w = n(shape, "width", 80), h = n(shape, "height", 160);
                int steps = 4;
                double swv = d(sw(shape));
                double[] ts = {0, 0.25, 0.5, 0.75, 1};
                StringBuilder p1 = new StringBuilder(), p2 = new StringBuilder();
                for (int i = 0; i < ts.length; i++) {
                    double t = ts[i];
                    double y = -h / 2 + t * h;
                    double x1 = w * 0.3 * Math.sin(t * Math.PI * 2);
                    double x2 = -w * 0.3 * Math.sin(t * Math.PI * 2);
                    if (i == 0) {
                        p1.append("M ").append(fmt(x1)).append(' ').append(fmt(y));
                        p2.append("M ").append(fmt(x2)).append(' ').append(fmt(y));
                    } else {
                        p1.append(" Q ").append(fmt(x1 + w * 0.4)).append(' ').append(fmt(y - h / (steps * 2))).append(' ').append(fmt(x1)).append(' ').append(fmt(y));
                        p2.append(" Q ").append(fmt(x2 - w * 0.4)).append(' ').append(fmt(y - h / (steps * 2))).append(' ').append(fmt(x2)).append(' ').append(fmt(y));
                    }
                }
                List<JsonNode> kids = new ArrayList<>();
                kids.add(node("Path", plain(p1.toString(), "none", strokeOf(shape, "#a0a0c8"), swv, d(opacity(shape)))));
                kids.add(node("Path", plain(p2.toString(), "none", strokeOf(shape, "#a0a0c8"), swv, d(opacity(shape)))));
                for (int i = 1; i < ts.length - 1; i++) {
                    double y = -h / 2 + ts[i] * h;
                    double x1 = w * 0.3 * Math.sin(ts[i] * Math.PI * 2), x2 = -w * 0.3 * Math.sin(ts[i] * Math.PI * 2);
                    kids.add(node("Line", line(new double[]{x1, y, x2, y}, or(get(shape, "fill"), "#c8c8e8"), swv * 1.5)));
                }
                return nodeWith("Group", copy(common), kids);
            }
            case "bioChromosome": {
                double w = n(shape, "width", 60), h = n(shape, "height", 140);
                double hw = w / 2, hh = h / 2;
                double armH = hh * 0.45, arm = hw * 0.45;
                String data = "M " + fmt(-arm) + " " + fmt(-hh) + " A " + fmt(arm) + " " + fmt(arm) + " 0 0 0 " + fmt(arm) + " " + fmt(-hh) + " V " + fmt(-armH)
                        + " A " + fmt(hw) + " " + fmt(hw) + " 0 0 1 " + fmt(arm) + " " + fmt(armH) + " V " + fmt(hh)
                        + " A " + fmt(arm) + " " + fmt(arm) + " 0 0 1 " + fmt(-arm) + " " + fmt(hh) + " V " + fmt(armH)
                        + " A " + fmt(hw) + " " + fmt(hw) + " 0 0 0 " + fmt(-arm) + " " + fmt(-armH) + " Z";
                ObjectNode band = obj();
                set(band, "radiusX", hw * 0.8);
                set(band, "radiusY", hh * 0.06);
                set(band, "fill", strokeOf(shape, "#a0a0c8"));
                set(band, "opacity", 0.5);
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")), node("Ellipse", band));
            }
            case "bioNeuron": {
                double w = n(shape, "width", 140), h = n(shape, "height", 140);
                double r = Math.min(w, h) * 0.12, swv = d(sw(shape));
                double[][] dendrites = {{-1, -1}, {-1, 0}, {-1, 1}, {0, -1}, {0, 1}, {1, -1}, {1, 0}};
                double dLen = Math.min(w, h) * 0.34;
                List<JsonNode> kids = new ArrayList<>();
                for (double[] dd : dendrites) {
                    ObjectNode l = line(new double[]{0, 0, dd[0] * dLen, dd[1] * dLen}, strokeOf(shape, "#a0a0c8"), swv * 0.8);
                    set(l, "opacity", opacity(shape));
                    kids.add(node("Line", l));
                }
                ObjectNode axon = line(new double[]{0, 0, 0, h * 0.45}, strokeOf(shape, "#a0a0c8"), swv * 1.4);
                set(axon, "opacity", opacity(shape));
                kids.add(node("Line", axon));
                kids.add(node("Circle", filledCircle(0, 0, r, shape, fillProps, "#c8c8e8", "#a0a0c8", false)));
                return nodeWith("Group", copy(common), kids);
            }
            case "bioVirus": {
                double r = Math.min(n(shape, "width", 120), n(shape, "height", 120)) / 2;
                int spikes = (int) n(shape, "spikes", 8);
                double swv = d(sw(shape));
                double spikeLen = r * 0.45;
                List<JsonNode> kids = new ArrayList<>();
                for (int i = 0; i < spikes; i++) {
                    double a = ((double) i / spikes) * Math.PI * 2;
                    ObjectNode l = line(new double[]{Math.cos(a) * r, Math.sin(a) * r, Math.cos(a) * (r + spikeLen), Math.sin(a) * (r + spikeLen)}, strokeOf(shape, "#a0a0c8"), swv);
                    l.put("lineCap", "round");
                    kids.add(node("Line", l));
                }
                kids.add(node("Circle", filledCircle(0, 0, r, shape, fillProps, "#c8c8e8", "#a0a0c8", false)));
                return nodeWith("Group", copy(common), kids);
            }
            case "bioAntibody": {
                double w = n(shape, "width", 100), h = n(shape, "height", 120), swv = d(sw(shape));
                double aw = w * 0.4, ah = h * 0.35, stemH = h * 0.45, er = w * 0.16;
                List<JsonNode> kids = new ArrayList<>();
                ObjectNode l1 = line(new double[]{0, h / 2, 0, ah - h / 2 + stemH * 0.1}, strokeOf(shape, "#a0a0c8"), swv * 1.2);
                l1.put("lineCap", "round");
                set(l1, "opacity", opacity(shape));
                kids.add(node("Line", l1));
                ObjectNode l2 = line(new double[]{0, stemH * 0.1 - h / 2, aw, -h / 2 + ah * 0.3}, strokeOf(shape, "#a0a0c8"), swv);
                l2.put("lineCap", "round");
                set(l2, "opacity", opacity(shape));
                kids.add(node("Line", l2));
                ObjectNode l3 = line(new double[]{0, stemH * 0.1 - h / 2, -aw, -h / 2 + ah * 0.3}, strokeOf(shape, "#a0a0c8"), swv);
                l3.put("lineCap", "round");
                set(l3, "opacity", opacity(shape));
                kids.add(node("Line", l3));
                kids.add(node("Circle", filledCircle(aw, -h / 2 + ah * 0.3, er, shape, fillProps, "#c8c8e8", "#a0a0c8", true)));
                kids.add(node("Circle", filledCircle(-aw, -h / 2 + ah * 0.3, er, shape, fillProps, "#c8c8e8", "#a0a0c8", true)));
                return nodeWith("Group", copy(common), kids);
            }
            case "bioEnzyme": {
                double w = n(shape, "width", 100), h = n(shape, "height", 90);
                double hw = w / 2, hh = h / 2;
                String data = "M " + fmt(-hw) + " 0 Q " + fmt(-hw * 0.8) + " " + fmt(-hh * 1.4) + " 0 " + fmt(-hh * 0.7)
                        + " Q " + fmt(hw * 0.8) + " " + fmt(-hh * 0.3) + " " + fmt(hw * 0.6) + " " + fmt(-hh * 1.1)
                        + " Q " + fmt(hw * 1.4) + " " + fmt(-hh * 0.4) + " " + fmt(hw) + " 0"
                        + " Q " + fmt(hw * 1.4) + " " + fmt(hh * 0.4) + " " + fmt(hw * 0.6) + " " + fmt(hh * 1.1)
                        + " Q 0 " + fmt(hh * 0.5) + " " + fmt(-hw * 0.5) + " " + fmt(hh * 1.0)
                        + " Q " + fmt(-hw * 1.2) + " " + fmt(hh * 0.3) + " " + fmt(-hw) + " 0 Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "bioAnimalCell": {
                double w = n(shape, "width", 140), h = n(shape, "height", 140), r = Math.min(w, h) / 2;
                JsonNode accent = strokeOf(shape, "#a0a0c8");
                return group(common,
                        node("Circle", filledCircle(0, 0, r, shape, fillProps, "#d8d8f0", "#a0a0c8", false)),
                        node("Circle", dot(0, 0, r * 0.22, accent, 0.45, false)),
                        node("Circle", dot(r * 0.4, -r * 0.4, r * 0.12, accent, 0.3, true)),
                        node("Circle", dot(-r * 0.35, r * 0.4, r * 0.08, accent, 0.3, true)));
            }
            case "bioPlantCell": {
                double w = n(shape, "width", 140), h = n(shape, "height", 140), swv = d(sw(shape));
                double hw = w / 2, hh = h / 2;
                ObjectNode outer = obj();
                set(outer, "width", w);
                set(outer, "height", h);
                set(outer, "x", -hw);
                set(outer, "y", -hh);
                set(outer, "cornerRadius", 6);
                assign(outer, bodyFill(shape, fillProps, "#c8e8c8"));
                set(outer, "stroke", strokeOf(shape, "#80a880"));
                set(outer, "strokeWidth", swv);
                set(outer, "opacity", opacity(shape));
                ObjectNode inner = obj();
                set(inner, "width", w * 0.85);
                set(inner, "height", h * 0.85);
                set(inner, "x", -hw * 0.85);
                set(inner, "y", -hh * 0.85);
                set(inner, "cornerRadius", 4);
                inner.put("fill", "none");
                set(inner, "stroke", strokeOf(shape, "#80a880"));
                set(inner, "strokeWidth", swv * 0.6);
                set(inner, "opacity", 0.5);
                return group(common, node("Rect", outer), node("Rect", inner), node("Circle", dot(0, 0, Math.min(w, h) * 0.18, strokeOf(shape, "#80a880"), 0.4, false)));
            }
            case "bioBasePair": {
                double w = n(shape, "width", 140), h = n(shape, "height", 40), swv = d(sw(shape));
                double bw = w * 0.38, bh = h * 0.7;
                ObjectNode left = obj();
                set(left, "x", -w / 2);
                set(left, "y", -bh / 2);
                set(left, "width", bw);
                set(left, "height", bh);
                set(left, "cornerRadius", 3);
                assign(left, bodyFill(shape, fillProps, "#c8c8e8"));
                set(left, "stroke", strokeOf(shape, "#a0a0c8"));
                set(left, "strokeWidth", swv);
                ObjectNode right = obj();
                set(right, "x", w / 2 - bw);
                set(right, "y", -bh / 2);
                set(right, "width", bw);
                set(right, "height", bh);
                set(right, "cornerRadius", 3);
                assign(right, bodyFill(shape, fillProps, "#c8e8c8"));
                set(right, "stroke", strokeOf(shape, "#80a880"));
                set(right, "strokeWidth", swv);
                ObjectNode link = line(new double[]{-w / 2 + bw, 0, w / 2 - bw, 0}, strokeOf(shape, "#a0a0c8"), swv);
                link.set("dash", arr(4, 3));
                return group(common, node("Rect", left), node("Rect", right), node("Line", link));
            }
            case "bioProteinChain": {
                double w = n(shape, "width", 180), h = n(shape, "height", 60), swv = d(sw(shape));
                int count = (int) n(shape, "nodes", 6);
                double step = w / (count - 1), r = Math.min(h * 0.3, step * 0.35);
                double[][] pts = new double[count][2];
                for (int i = 0; i < count; i++) pts[i] = new double[]{-w / 2 + i * step, Math.sin(i * 1.2) * h * 0.2};
                List<JsonNode> kids = new ArrayList<>();
                for (int i = 0; i < count - 1; i++) {
                    ObjectNode l = line(new double[]{pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1]}, strokeOf(shape, "#a0a0c8"), swv);
                    l.put("lineCap", "round");
                    kids.add(node("Line", l));
                }
                for (int i = 0; i < count; i++) {
                    ObjectNode c = obj();
                    set(c, "x", pts[i][0]);
                    set(c, "y", pts[i][1]);
                    set(c, "radius", r);
                    if (i % 2 == 0) assign(c, bodyFill(shape, fillProps, "#c8c8e8"));
                    else c.put("fill", "#c8e8c8");
                    set(c, "stroke", strokeOf(shape, "#a0a0c8"));
                    set(c, "strokeWidth", swv);
                    kids.add(node("Circle", c));
                }
                return nodeWith("Group", copy(common), kids);
            }

            // ── diagram shapes ────────────────────────────────────────────────────────────────────────────────────────────────
            case "diamond": {
                double w = n(shape, "width", 100), h = n(shape, "height", 100);
                return group(common, node("Path", filledPath("M 0 " + fmt(-h / 2) + " L " + fmt(w / 2) + " 0 L 0 " + fmt(h / 2) + " L " + fmt(-w / 2) + " 0 Z", shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "parallelogram": {
                double w = n(shape, "width", 120), h = n(shape, "height", 80), sk = n(shape, "skewX", 20);
                return group(common, node("Path", filledPath("M " + fmt(-w / 2 + sk) + " " + fmt(-h / 2) + " L " + fmt(w / 2) + " " + fmt(-h / 2) + " L " + fmt(w / 2 - sk) + " " + fmt(h / 2) + " L " + fmt(-w / 2) + " " + fmt(h / 2) + " Z", shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "trapezoid": {
                double w = n(shape, "width", 140), h = n(shape, "height", 80), tw = n(shape, "topWidth", 80);
                return group(common, node("Path", filledPath("M " + fmt(-tw / 2) + " " + fmt(-h / 2) + " L " + fmt(tw / 2) + " " + fmt(-h / 2) + " L " + fmt(w / 2) + " " + fmt(h / 2) + " L " + fmt(-w / 2) + " " + fmt(h / 2) + " Z", shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "heart": {
                double w = n(shape, "width", 100), h = n(shape, "height", 90);
                double hw = w / 2, hh = h / 2;
                String data = "M 0 " + fmt(hh * 0.5) + " C " + fmt(-hw * 1.5) + " " + fmt(-hh * 0.3) + " " + fmt(-hw * 1.8) + " " + fmt(-hh * 1.2) + " " + fmt(-hw) + " " + fmt(-hh * 0.8)
                        + " C " + fmt(-hw * 0.3) + " " + fmt(-hh * 1.3) + " 0 " + fmt(-hh * 0.6) + " 0 " + fmt(-hh * 0.4)
                        + " C 0 " + fmt(-hh * 0.6) + " " + fmt(hw * 0.3) + " " + fmt(-hh * 1.3) + " " + fmt(hw) + " " + fmt(-hh * 0.8)
                        + " C " + fmt(hw * 1.8) + " " + fmt(-hh * 1.2) + " " + fmt(hw * 1.5) + " " + fmt(-hh * 0.3) + " 0 " + fmt(hh * 0.5) + " Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#e8c8c8", "#c8a0a0")));
            }
            case "cloud": {
                double w = n(shape, "width", 140), h = n(shape, "height", 90);
                double r1 = h * 0.35, r2 = h * 0.28, r3 = h * 0.22;
                double cx = -w * 0.2;
                String data = "M " + fmt(-w / 2 + r3) + " " + fmt(h / 4) + " A" + fmt(r3) + " " + fmt(r3) + " 0 0 1 " + fmt(-w / 2 + r3) + " " + fmt(h / 4 - r3 * 2)
                        + " A" + fmt(r2) + " " + fmt(r2) + " 0 0 1 " + fmt(cx) + " " + fmt(-h / 2 + r1)
                        + " A" + fmt(r1) + " " + fmt(r1) + " 0 0 1 " + fmt(w * 0.15) + " " + fmt(-h / 4)
                        + " A" + fmt(r2) + " " + fmt(r2) + " 0 0 1 " + fmt(w / 2 - r3) + " " + fmt(h / 4 - r3 * 2)
                        + " A" + fmt(r3) + " " + fmt(r3) + " 0 0 1 " + fmt(w / 2 - r3) + " " + fmt(h / 4) + " Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "cross": {
                double w = n(shape, "width", 100), h = n(shape, "height", 100), aw = n(shape, "armWidth", 30);
                double ax = aw / 2, ay = aw / 2;
                String data = "M " + fmt(-ax) + " " + fmt(-h / 2) + " H " + fmt(ax) + " V " + fmt(-ay) + " H " + fmt(w / 2) + " V " + fmt(ay) + " H " + fmt(ax) + " V " + fmt(h / 2)
                        + " H " + fmt(-ax) + " V " + fmt(ay) + " H " + fmt(-w / 2) + " V " + fmt(-ay) + " H " + fmt(-ax) + " Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "arrowShape": {
                double w = n(shape, "width", 120), h = n(shape, "height", 80);
                double neck = h * 0.55, tip = w * 0.6;
                String data = "M " + fmt(-w / 2) + " " + fmt(-neck / 2) + " H " + fmt(tip - w / 2) + " V " + fmt(-h / 2) + " L " + fmt(w / 2) + " 0 L " + fmt(tip - w / 2) + " " + fmt(h / 2)
                        + " V " + fmt(neck / 2) + " H " + fmt(-w / 2) + " Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "database": {
                double w = n(shape, "width", 100), h = n(shape, "height", 120), ry = h * 0.1;
                String body = "M " + fmt(-w / 2) + " " + fmt(-h / 2 + ry) + " A " + fmt(w / 2) + " " + fmt(ry) + " 0 0 0 " + fmt(w / 2) + " " + fmt(-h / 2 + ry)
                        + " L " + fmt(w / 2) + " " + fmt(h / 2 - ry) + " A " + fmt(w / 2) + " " + fmt(ry) + " 0 0 1 " + fmt(-w / 2) + " " + fmt(h / 2 - ry) + " Z";
                ObjectNode top = obj();
                top.put("data", "M " + fmt(-w / 2) + " " + fmt(-h / 2 + ry) + " A " + fmt(w / 2) + " " + fmt(ry) + " 0 0 1 " + fmt(w / 2) + " " + fmt(-h / 2 + ry));
                top.put("fill", "none");
                set(top, "stroke", strokeOf(shape, "#a0a0c8"));
                set(top, "strokeWidth", sw(shape));
                set(top, "opacity", opacity(shape));
                return group(common, node("Path", filledPath(body, shape, fillProps, "#c8c8e8", "#a0a0c8")), node("Path", top));
            }
            case "document": {
                double w = n(shape, "width", 140), h = n(shape, "height", 90);
                String data = "M " + fmt(-w / 2) + " " + fmt(-h / 2) + " H " + fmt(w / 2) + " V " + fmt(h / 2 - h * 0.2) + " Q " + fmt(w * 0.2) + " " + fmt(h / 2 + h * 0.1) + " 0 " + fmt(h / 2 - h * 0.1)
                        + " Q " + fmt(-w * 0.2) + " " + fmt(h / 2 - h * 0.3) + " " + fmt(-w / 2) + " " + fmt(h / 2 - h * 0.1) + " Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "delay": {
                double w = n(shape, "width", 140), h = n(shape, "height", 80), rr = h / 2;
                String data = "M " + fmt(-w / 2) + " " + fmt(-h / 2) + " H " + fmt(w / 2 - rr) + " A " + fmt(rr) + " " + fmt(rr) + " 0 0 1 " + fmt(w / 2 - rr) + " " + fmt(h / 2) + " H " + fmt(-w / 2) + " Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "storedData": {
                double w = n(shape, "width", 140), h = n(shape, "height", 80), rr = h / 4;
                String data = "M " + fmt(-w / 2 + rr) + " " + fmt(-h / 2) + " H " + fmt(w / 2) + " A " + fmt(rr) + " " + fmt(rr) + " 0 0 1 " + fmt(w / 2) + " " + fmt(h / 2)
                        + " H " + fmt(-w / 2 + rr) + " A " + fmt(rr) + " " + fmt(rr) + " 0 0 0 " + fmt(-w / 2 + rr) + " " + fmt(-h / 2) + " Z";
                return group(common, node("Path", filledPath(data, shape, fillProps, "#c8c8e8", "#a0a0c8")));
            }
            case "flowOr": {
                double r = Math.min(n(shape, "width", 80), n(shape, "height", 80)) / 2;
                double swv = d(sw(shape));
                return group(common,
                        node("Circle", filledCircle(0, 0, r, shape, fillProps, "#c8c8e8", "#a0a0c8", false)),
                        node("Line", line(new double[]{-r, 0, r, 0}, strokeOf(shape, "#a0a0c8"), swv * 0.7)),
                        node("Line", line(new double[]{0, -r, 0, r}, strokeOf(shape, "#a0a0c8"), swv * 0.7)));
            }
            default:
                return null; // the editor draws nothing for any other type
        }
    }

    private static ObjectNode dot(double x, double y, double radius, JsonNode fill, double opacity, boolean positioned) {
        ObjectNode a = obj();
        if (positioned) {
            set(a, "x", x);
            set(a, "y", y);
        }
        set(a, "radius", radius);
        set(a, "fill", fill);
        set(a, "opacity", opacity);
        return a;
    }
}
