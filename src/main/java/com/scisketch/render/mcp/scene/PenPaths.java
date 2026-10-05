package com.scisketch.render.mcp.scene;

import com.scisketch.render.mcp.McpToolException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The illustration pen tool's geometry, in Java: anchors with optional Bezier handles, their SVG path string, and a parser that turns
 * any SVG path ({@code d}) into the same anchors. A faithful port of {@code scisketch-client/src/utils/PathGeometry.js}
 * ({@code segmentsToPathData}, {@code pathDataToSegmentGroups}), so a path written here is the same {@code path} node the editor's pen
 * produces: it can be edited point by point in the editor, converted, combined, and drawn by every renderer.
 *
 * <p>Handles are stored RELATIVE to their anchor, as in the editor. Pure and side-effect free; all inputs are bounded.</p>
 */
public final class PenPaths {
    public static final int MAX_ANCHORS_PER_PATH = 2000;
    public static final int MAX_CONTOURS_PER_SVG = 60;
    public static final int MAX_SVG_CHARS = 20_000;
    public static final double LIMIT = 20_000;

    private PenPaths() {
    }

    /** One pen anchor: a point with an optional incoming and outgoing handle (offsets from the point). */
    public static final class Anchor {
        public double x, y, inX, inY, outX, outY;

        public Anchor(double x, double y) {
            this.x = x;
            this.y = y;
        }

        public Anchor(double x, double y, double inX, double inY, double outX, double outY) {
            this(x, y);
            this.inX = inX;
            this.inY = inY;
            this.outX = outX;
            this.outY = outY;
        }

        Anchor copy() {
            return new Anchor(x, y, inX, inY, outX, outY);
        }
    }

    /** One pen stroke: its anchors and whether the last joins back to the first. */
    public record Contour(List<Anchor> anchors, boolean closed) {
        /** {minX, minY, maxX, maxY} of the anchor points (not the handles), the box the editor uses as the node's size. */
        public double[] bounds() {
            double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (Anchor a : anchors) {
                minX = Math.min(minX, a.x);
                minY = Math.min(minY, a.y);
                maxX = Math.max(maxX, a.x);
                maxY = Math.max(maxY, a.y);
            }
            return new double[] {minX, minY, maxX, maxY};
        }

        /** The same contour scaled by {@code scale} and moved by ({@code dx}, {@code dy}); handles scale with it. */
        public Contour transformed(double scale, double dx, double dy) {
            List<Anchor> out = new ArrayList<>(anchors.size());
            for (Anchor a : anchors) {
                out.add(new Anchor(a.x * scale + dx, a.y * scale + dy, a.inX * scale, a.inY * scale, a.outX * scale, a.outY * scale));
            }
            return new Contour(out, closed);
        }

        /** The same contour with every anchor moved by (-dx, -dy): the editor stores segments relative to the node's top-left. */
        public Contour relativeTo(double dx, double dy) {
            return transformed(1, -dx, -dy);
        }
    }

    // ---- anchors -> path data (segmentsToPathData) --------------------------------------------------------------

    /** {@code Math.round(n * 1e6) / 1e6} printed the way JavaScript prints a number, so the string matches the editor's. */
    static String fmt(double n) {
        double r = Math.round(n * 1e6) / 1e6;
        if (r == 0) return "0";
        if (r == Math.rint(r) && Math.abs(r) < 1e15) return Long.toString((long) r);
        return BigDecimal.valueOf(r).stripTrailingZeros().toPlainString();
    }

    public static String toPathData(List<Anchor> segments, boolean closed) {
        if (segments == null || segments.isEmpty()) return "";
        int n = segments.size();
        StringBuilder d = new StringBuilder("M ").append(fmt(segments.get(0).x)).append(' ').append(fmt(segments.get(0).y));
        boolean closingEdgeIsCurve = false;
        for (int i = 0; i < n - 1; i++) {
            Anchor cur = segments.get(i);
            Anchor next = segments.get(i + 1);
            if (cur.outX == 0 && cur.outY == 0 && next.inX == 0 && next.inY == 0) {
                d.append(" L ").append(fmt(next.x)).append(' ').append(fmt(next.y));
            } else {
                d.append(" C ").append(fmt(cur.x + cur.outX)).append(' ').append(fmt(cur.y + cur.outY)).append(' ')
                        .append(fmt(next.x + next.inX)).append(' ').append(fmt(next.y + next.inY)).append(' ')
                        .append(fmt(next.x)).append(' ').append(fmt(next.y));
            }
        }
        if (closed && n > 1) {
            Anchor last = segments.get(n - 1);
            Anchor first = segments.get(0);
            closingEdgeIsCurve = last.outX != 0 || last.outY != 0 || first.inX != 0 || first.inY != 0;
            if (closingEdgeIsCurve) {
                d.append(" C ").append(fmt(last.x + last.outX)).append(' ').append(fmt(last.y + last.outY)).append(' ')
                        .append(fmt(first.x + first.inX)).append(' ').append(fmt(first.y + first.inY)).append(' ')
                        .append(fmt(first.x)).append(' ').append(fmt(first.y));
            }
        }
        if (closed && !closingEdgeIsCurve) d.append(" Z");
        return d.toString();
    }

    // ---- SVG path string -> contours (pathDataToSegmentGroups) -------------------------------------------------------

    /**
     * Parses an SVG path string into one {@link Contour} per subpath. Handles every command (M L H V C S Q T A Z, absolute and relative,
     * implicit repeats, compact arc flags): arcs become cubic curves and quadratics are raised to cubic, exactly the editor's normalisation.
     */
    public static List<Contour> parseSvgPath(String d) {
        if (d == null || d.isBlank()) throw new McpToolException("The SVG path is empty.");
        if (d.length() > MAX_SVG_CHARS) throw new McpToolException("The SVG path is longer than " + MAX_SVG_CHARS + " characters; split it into several paths.");
        Scanner sc = new Scanner(d);
        List<Contour> out = new ArrayList<>();
        List<Anchor> cur = null;
        boolean closed = false;
        double cx = 0, cy = 0, sx = 0, sy = 0;      // current point, subpath start
        double lcx = 0, lcy = 0;                    // last cubic control point (for S)
        double lqx = 0, lqy = 0;                    // last quadratic control point (for T)
        char prevCmd = ' ';
        int anchors = 0;

        char cmd = ' ';
        while (true) {
            sc.skipSeparators();
            if (sc.atEnd()) break;
            if (sc.peekIsCommand()) {
                cmd = sc.next();
                if (cmd == 'Z' || cmd == 'z') {
                    if (cur != null) closed = true;
                    cx = sx;
                    cy = sy;
                    prevCmd = 'Z';
                    continue;
                }
            } else if (cmd == ' ') {
                throw new McpToolException("The SVG path must start with M (move to).");
            } else if (cmd == 'Z' || cmd == 'z') {
                throw new McpToolException("Unexpected number after Z in the SVG path.");
            }
            boolean rel = Character.isLowerCase(cmd);
            char up = Character.toUpperCase(cmd);
            if ((up != 'M') && cur == null && prevCmd != 'Z') throw new McpToolException("The SVG path must start with M (move to).");

            // a drawing command after Z starts a new subpath at the previous start point
            if (up != 'M' && prevCmd == 'Z') {
                flush(out, cur, closed);
                cur = new ArrayList<>();
                cur.add(new Anchor(sx, sy));
                cx = sx;
                cy = sy;
                closed = false;
            }

            switch (up) {
                case 'M' -> {
                    double x = sc.number(), y = sc.number();
                    if (rel) { x += cx; y += cy; }
                    flush(out, cur, closed);
                    cur = new ArrayList<>();
                    closed = false;
                    cur.add(new Anchor(x, y));
                    cx = sx = x;
                    cy = sy = y;
                    cmd = rel ? 'l' : 'L';   // further coordinate pairs are implicit line-tos
                    lcx = cx; lcy = cy; lqx = cx; lqy = cy;
                }
                case 'L' -> {
                    double x = sc.number(), y = sc.number();
                    if (rel) { x += cx; y += cy; }
                    cur.add(new Anchor(x, y));
                    cx = x; cy = y; lcx = cx; lcy = cy; lqx = cx; lqy = cy;
                }
                case 'H' -> {
                    double x = sc.number();
                    if (rel) x += cx;
                    cur.add(new Anchor(x, cy));
                    cx = x; lcx = cx; lcy = cy; lqx = cx; lqy = cy;
                }
                case 'V' -> {
                    double y = sc.number();
                    if (rel) y += cy;
                    cur.add(new Anchor(cx, y));
                    cy = y; lcx = cx; lcy = cy; lqx = cx; lqy = cy;
                }
                case 'C', 'S' -> {
                    double c1x, c1y;
                    if (up == 'C') {
                        c1x = sc.number(); c1y = sc.number();
                        if (rel) { c1x += cx; c1y += cy; }
                    } else {   // smooth: reflect the previous cubic control point (or use the current point)
                        boolean prevCubic = prevCmd == 'C' || prevCmd == 'S';
                        c1x = prevCubic ? 2 * cx - lcx : cx;
                        c1y = prevCubic ? 2 * cy - lcy : cy;
                    }
                    double c2x = sc.number(), c2y = sc.number(), x = sc.number(), y = sc.number();
                    if (rel) { c2x += cx; c2y += cy; x += cx; y += cy; }
                    cubic(cur, c1x, c1y, c2x, c2y, x, y);
                    lcx = c2x; lcy = c2y; cx = x; cy = y; lqx = cx; lqy = cy;
                }
                case 'Q', 'T' -> {
                    double qx, qy;
                    if (up == 'Q') {
                        qx = sc.number(); qy = sc.number();
                        if (rel) { qx += cx; qy += cy; }
                    } else {
                        boolean prevQuad = prevCmd == 'Q' || prevCmd == 'T';
                        qx = prevQuad ? 2 * cx - lqx : cx;
                        qy = prevQuad ? 2 * cy - lqy : cy;
                    }
                    double x = sc.number(), y = sc.number();
                    if (rel) { x += cx; y += cy; }
                    Anchor prev = cur.get(cur.size() - 1);
                    cubic(cur, prev.x + 2.0 / 3 * (qx - prev.x), prev.y + 2.0 / 3 * (qy - prev.y), x + 2.0 / 3 * (qx - x), y + 2.0 / 3 * (qy - y), x, y);
                    lqx = qx; lqy = qy; cx = x; cy = y; lcx = cx; lcy = cy;
                }
                case 'A' -> {
                    double rx = sc.number(), ry = sc.number(), rot = sc.number();
                    boolean large = sc.flag(), sweep = sc.flag();
                    double x = sc.number(), y = sc.number();
                    if (rel) { x += cx; y += cy; }
                    arc(cur, cx, cy, rx, ry, rot, large, sweep, x, y);
                    cx = x; cy = y; lcx = cx; lcy = cy; lqx = cx; lqy = cy;
                }
                default -> throw new McpToolException("Unsupported SVG path command '" + cmd + "'.");
            }
            prevCmd = up;
            anchors = 0;
            if (cur != null) anchors = cur.size();
            if (anchors > MAX_ANCHORS_PER_PATH) throw new McpToolException("A path has more than " + MAX_ANCHORS_PER_PATH + " points; split it or simplify it.");
            if (out.size() > MAX_CONTOURS_PER_SVG) throw new McpToolException("The SVG path has more than " + MAX_CONTOURS_PER_SVG + " subpaths.");
        }
        flush(out, cur, closed);
        if (out.isEmpty()) throw new McpToolException("The SVG path draws nothing (it needs at least two points).");
        if (out.size() > MAX_CONTOURS_PER_SVG) throw new McpToolException("The SVG path has more than " + MAX_CONTOURS_PER_SVG + " subpaths.");
        for (Contour c : out) {
            for (Anchor a : c.anchors()) checkRange(a);
        }
        return out;
    }

    /** Ends a subpath: a path that finishes where it started counts as closed, folding the duplicate last anchor into the first. */
    private static void flush(List<Contour> out, List<Anchor> cur, boolean closed) {
        if (cur == null || cur.size() < 2) return;
        if (cur.size() > 1) {
            Anchor last = cur.get(cur.size() - 1);
            Anchor first = cur.get(0);
            if (Math.abs(last.x - first.x) < 1e-6 && Math.abs(last.y - first.y) < 1e-6) {
                first.inX = last.inX;
                first.inY = last.inY;
                cur.remove(cur.size() - 1);
                closed = true;
            }
        }
        if (cur.size() >= 2) out.add(new Contour(cur, closed));
    }

    private static void cubic(List<Anchor> cur, double c1x, double c1y, double c2x, double c2y, double x, double y) {
        Anchor prev = cur.get(cur.size() - 1);
        prev.outX = c1x - prev.x;
        prev.outY = c1y - prev.y;
        Anchor next = new Anchor(x, y);
        next.inX = c2x - x;
        next.inY = c2y - y;
        cur.add(next);
    }

    /** SVG elliptical arc (endpoint form) to cubic curves, in pieces of at most 90 degrees (the standard conversion). */
    private static void arc(List<Anchor> cur, double x1, double y1, double rx, double ry, double rotDeg, boolean large, boolean sweep, double x2, double y2) {
        if (x1 == x2 && y1 == y2) return;
        rx = Math.abs(rx);
        ry = Math.abs(ry);
        if (rx == 0 || ry == 0) {
            cur.add(new Anchor(x2, y2));
            return;
        }
        double phi = Math.toRadians(rotDeg % 360);
        double cosPhi = Math.cos(phi), sinPhi = Math.sin(phi);
        double dx = (x1 - x2) / 2, dy = (y1 - y2) / 2;
        double x1p = cosPhi * dx + sinPhi * dy;
        double y1p = -sinPhi * dx + cosPhi * dy;
        double lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry);
        if (lambda > 1) {
            double s = Math.sqrt(lambda);
            rx *= s;
            ry *= s;
        }
        double num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p;
        double den = rx * rx * y1p * y1p + ry * ry * x1p * x1p;
        double coef = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, num / den));
        double cxp = coef * (rx * y1p / ry);
        double cyp = coef * -(ry * x1p / rx);
        double cx = cosPhi * cxp - sinPhi * cyp + (x1 + x2) / 2;
        double cy = sinPhi * cxp + cosPhi * cyp + (y1 + y2) / 2;
        double theta1 = angle(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry);
        double dTheta = angle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry);
        if (!sweep && dTheta > 0) dTheta -= 2 * Math.PI;
        if (sweep && dTheta < 0) dTheta += 2 * Math.PI;

        // svgpath (what the editor uses) approximates the arc with equal pieces of at most 90 degrees
        int pieces = Math.max(1, (int) Math.ceil(Math.abs(dTheta) / (Math.PI / 2) - 1e-9));
        double delta = dTheta / pieces;
        double t = 4.0 / 3 * Math.tan(delta / 4);
        double a1 = theta1;
        for (int i = 0; i < pieces; i++) {
            double a2 = a1 + delta;
            double cos1 = Math.cos(a1), sin1 = Math.sin(a1), cos2 = Math.cos(a2), sin2 = Math.sin(a2);
            // control points on the unit circle, then scaled, rotated and moved onto the ellipse
            double e1x = cos1 - t * sin1, e1y = sin1 + t * cos1;
            double e2x = cos2 + t * sin2, e2y = sin2 - t * cos2;
            double c1x = cosPhi * rx * e1x - sinPhi * ry * e1y + cx, c1y = sinPhi * rx * e1x + cosPhi * ry * e1y + cy;
            double c2x = cosPhi * rx * e2x - sinPhi * ry * e2y + cx, c2y = sinPhi * rx * e2x + cosPhi * ry * e2y + cy;
            double ex = cosPhi * rx * cos2 - sinPhi * ry * sin2 + cx, ey = sinPhi * rx * cos2 + cosPhi * ry * sin2 + cy;
            if (i == pieces - 1) {
                ex = x2;
                ey = y2;
            }
            cubic(cur, c1x, c1y, c2x, c2y, ex, ey);
            a1 = a2;
        }
    }

    private static double angle(double ux, double uy, double vx, double vy) {
        double dot = ux * vx + uy * vy;
        double len = Math.sqrt(ux * ux + uy * uy) * Math.sqrt(vx * vx + vy * vy);
        double a = Math.acos(Math.max(-1, Math.min(1, dot / len)));
        return (ux * vy - uy * vx) < 0 ? -a : a;
    }

    /** Rejects NaN, infinite and absurd coordinates before they reach a saved document. */
    public static void checkRange(Anchor a) {
        for (double v : new double[] {a.x, a.y, a.inX, a.inY, a.outX, a.outY}) {
            if (Double.isNaN(v) || Double.isInfinite(v) || Math.abs(v) > LIMIT) {
                throw new McpToolException("A coordinate is out of range (after scaling and moving, every point and handle must be within +/-" + (long) LIMIT + " px).");
            }
        }
    }

    /** Minimal tokenizer for SVG path data. */
    private static final class Scanner {
        private final String s;
        private int i;

        Scanner(String s) {
            this.s = s;
        }

        void skipSeparators() {
            while (i < s.length() && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',')) i++;
        }

        boolean atEnd() {
            return i >= s.length();
        }

        boolean peekIsCommand() {
            return "MmLlHhVvCcSsQqTtAaZz".indexOf(s.charAt(i)) >= 0;
        }

        char next() {
            return s.charAt(i++);
        }

        double number() {
            skipSeparators();
            int start = i;
            if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
            int digits = 0;
            while (i < s.length() && Character.isDigit(s.charAt(i))) { i++; digits++; }
            if (i < s.length() && s.charAt(i) == '.') {
                i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) { i++; digits++; }
            }
            if (digits == 0) throw new McpToolException("Expected a number in the SVG path at position " + start + ".");
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                int save = i;
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                int expDigits = 0;
                while (i < s.length() && Character.isDigit(s.charAt(i))) { i++; expDigits++; }
                if (expDigits == 0) i = save;
            }
            try {
                return Double.parseDouble(s.substring(start, i));
            } catch (NumberFormatException e) {
                throw new McpToolException("Bad number in the SVG path at position " + start + ".");
            }
        }

        /** An arc flag: a single 0 or 1, which SVG allows without any separator after it. */
        boolean flag() {
            skipSeparators();
            if (i >= s.length() || (s.charAt(i) != '0' && s.charAt(i) != '1')) throw new McpToolException("Expected an arc flag (0 or 1) in the SVG path at position " + i + ".");
            return s.charAt(i++) == '1';
        }
    }
}
