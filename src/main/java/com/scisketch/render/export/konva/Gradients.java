package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static com.scisketch.render.export.konva.Js.*;

/** Port of the editor's {@code GradientUtils.getKonvaGradientProps} (client {@code utils/ShapeUtils.jsx}). */
final class Gradients {
    /** {@code shapes.fallbackFill} of the client theme: what a shape with no usable fill is drawn with. */
    static final String FALLBACK_FILL = "#000";

    private Gradients() {
    }

    static boolean isGradient(JsonNode fill) {
        return fill != null && fill.isObject() && "linear-gradient".equals(get(fill, "type").asText(null));
    }

    private static ObjectNode point(double x, double y) {
        ObjectNode p = obj();
        set(p, "x", x);
        set(p, "y", y);
        return p;
    }

    /** The props to spread onto a Konva node for this shape's fill. A key set to UNDEFINED means "remove the fill". */
    static ObjectNode konvaProps(ObjectNode shape) {
        ObjectNode out = obj();
        JsonNode cfg = get(shape, "fillConfig");
        if (cfg.isObject()) {
            String type = get(shape, "type").asText("");
            boolean isCircle = type.equals("circle") || type.equals("ellipse");
            JsonNode width = get(shape, "width");
            double radius = d(or(get(shape, "radius"), truthy(width) ? num(d(width) / 2) : num(50)));
            double extentW = d(or(width, radius * 2));
            double extentH = d(or(get(shape, "height"), radius * 2));
            double extent = Math.max(extentW, extentH);
            double angleRad = (d(or(get(cfg, "angle"), 90)) * Math.PI) / 180;

            ArrayNode stops = F.arrayNode();
            JsonNode cfgStops = get(cfg, "stops");
            JsonNode colorStops = get(cfg, "colorStops");
            if (cfgStops.isArray() && cfgStops.size() > 0) {
                if (cfgStops.get(0).isObject() || cfgStops.get(0).isNull()) {
                    for (JsonNode s : cfgStops) {
                        if (s != null && s.isObject() && !isUndefined(get(s, "offset")) && truthy(get(s, "color"))) {
                            stops.add(get(s, "offset"));
                            stops.add(get(s, "color"));
                        }
                    }
                } else {
                    cfgStops.forEach(stops::add);
                }
            } else if (colorStops.isArray() && colorStops.size() > 0) {
                for (JsonNode s : colorStops) {
                    if (s != null && s.isObject() && !isUndefined(get(s, "offset")) && truthy(get(s, "color"))) {
                        stops.add(get(s, "offset"));
                        stops.add(get(s, "color"));
                    }
                }
            }
            if (stops.size() == 0) {
                stops.add(num(0)).add("#ffffff").add(num(1)).add("#000000");
            }

            // only rect/rectangle draw from a top-left origin; every other shape draws centred at local (0,0)
            boolean topLeft = type.equals("rect") || type.equals("rectangle");
            double originX = topLeft ? extentW / 2 : 0;
            double originY = topLeft ? extentH / 2 : 0;

            out.set("fill", UNDEFINED);
            if ("radial".equalsIgnoreCase(get(cfg, "type").asText(""))) {
                double gradRadius = isCircle ? radius : extent / 2;
                out.put("fillPriority", "radial-gradient");
                out.set("fillRadialGradientStartPoint", point(originX, originY));
                set(out, "fillRadialGradientStartRadius", 0);
                out.set("fillRadialGradientEndPoint", point(originX, originY));
                set(out, "fillRadialGradientEndRadius", gradRadius);
                out.set("fillRadialGradientColorStops", stops);
            } else {
                double dx = Math.cos(angleRad) * extent;
                double dy = Math.sin(angleRad) * extent;
                out.put("fillPriority", "linear-gradient");
                out.set("fillLinearGradientStartPoint", point(originX - dx / 2, originY - dy / 2));
                out.set("fillLinearGradientEndPoint", point(originX + dx / 2, originY + dy / 2));
                out.set("fillLinearGradientColorStops", stops);
            }
            return out;
        }

        JsonNode fill = get(shape, "fill");
        if (!isGradient(fill)) {
            // fill === null is a deliberate "no fill" (an open pen path); undefined still falls back to the default fill
            if (fill.isNull()) {
                out.set("fill", UNDEFINED);
                return out;
            }
            out.put("fill", isString(fill) ? fill.textValue() : FALLBACK_FILL);
            return out;
        }

        double radius = d(or(get(shape, "radius"), truthy(get(shape, "width")) ? num(d(get(shape, "width")) / 2) : num(50)));
        out.set("fillLinearGradientStartPoint", point(0, -radius));
        out.set("fillLinearGradientEndPoint", point(0, radius));
        JsonNode stops = or(get(fill, "colorStops"), F.arrayNode());
        out.set("fillLinearGradientColorStops", stops);
        return out;
    }
}
