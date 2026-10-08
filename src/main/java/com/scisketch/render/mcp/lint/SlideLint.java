package com.scisketch.render.mcp.lint;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.scene.SceneOps;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Layout and legibility checks for one illustration slide, run on what the renderer MEASURED (true bounds, wrapped text, draw order, the colour
 * behind each text) together with the saved scene graph (types, fills, line ends). A pure function: no browser, no I/O, so each rule is tested on
 * small synthetic slides.
 *
 * <p>Issues carry a message KEY and params, not prose: the text lives in the i18n bundles ({@code lint.*}) so the editor shows it translated and the
 * MCP tool renders the English one ({@link LintMessages}). Tunables and keys come from {@code lint/rules.json} ({@link LintConfig}), shared with
 * the client's port of these rules ({@code scisketch-client/src/features/sketch/lint/slideLint.js}); {@code LintParityTest} keeps the two identical,
 * so a change here needs the same change there. Where a safe numeric fix exists it is given in the arguments {@code update_nodes} takes.</p>
 */
public final class SlideLint {
    public static final String ERROR = "error";
    public static final String WARNING = "warning";
    public static final String INFO = "info";
    private static final LintConfig CFG = LintConfig.get();
    /** Every rule id, in report order; also the values {@code ignore} accepts. */
    public static final List<String> RULES = CFG.ruleIds();
    public static final int MAX_ISSUES = (int) CFG.global("maxIssues");

    public record Options(double marginPercent, double minFontPx, Set<String> ignore) {
        public static Options defaults() {
            return new Options(CFG.global("defaultMarginPercent"), CFG.global("defaultMinFontPx"), Set.of());
        }
    }

    /** A rectangle in canvas px. */
    public record Box(double x, double y, double width, double height) {
        public double right() {
            return x + width;
        }

        public double bottom() {
            return y + height;
        }

        double area() {
            return Math.max(0, width) * Math.max(0, height);
        }

        Box intersection(Box o) {
            double l = Math.max(x, o.x), t = Math.max(y, o.y), r = Math.min(right(), o.right()), b = Math.min(bottom(), o.bottom());
            return r > l && b > t ? new Box(l, t, r - l, b - t) : null;
        }

        Box union(Box o) {
            double l = Math.min(x, o.x), t = Math.min(y, o.y), r = Math.max(right(), o.right()), b = Math.max(bottom(), o.bottom());
            return new Box(l, t, r - l, b - t);
        }

        boolean contains(double px, double py) {
            return px >= x && px <= right() && py >= y && py <= bottom();
        }

        double distanceTo(double px, double py) {
            double dx = Math.max(Math.max(x - px, 0), px - right());
            double dy = Math.max(Math.max(y - py, 0), py - bottom());
            return Math.hypot(dx, dy);
        }
    }

    /** One finding: {@code key}/{@code adviceKey} are i18n keys, {@code params} their placeholders; {@code updates} are {@code update_nodes} arguments. */
    public record Issue(String rule, String severity, List<String> nodeIds, String key, Map<String, Object> params, Box region, List<Map<String, Object>> updates,
            String adviceKey) {
    }

    public record Report(int width, int height, int objects, List<Issue> issues, int omitted) {
        public long count(String severity) {
            return issues.stream().filter(i -> i.severity().equals(severity)).count();
        }
    }

    // ---- model --------------------------------------------------------------------------------------------

    private enum Kind { TEXT, LINE, IMAGE, GROUP, SHAPE }

    private record Part(String text, double fontSize, String family, String style, String fill, int lines, double maxLineWidth, String align, Box rect,
            double bgLuminance, double bgSpread, boolean hasBackground) {
        /** The area the glyphs really occupy: the text box is as wide as its wrap width, which is often wider than the text. */
        Box extent(double pad) {
            double w = maxLineWidth > 0 ? Math.min(rect.width(), maxLineWidth + pad) : rect.width();
            double x = switch (align) {
                case "center" -> rect.x() + (rect.width() - w) / 2;
                case "right" -> rect.right() - w;
                default -> rect.x();
            };
            return new Box(x, rect.y(), w, rect.height());
        }
    }

    private static final class Item {
        String id;
        String type;
        Kind kind;
        Box rect;
        int z;
        double opacity;
        boolean visible;
        boolean topLevel;
        boolean fullBleed;
        JsonNode props;
        JsonNode def;
        List<Part> parts = new ArrayList<>();

        boolean filled() {
            JsonNode f = props.path("fill");
            return f.isTextual() && Colours.isVisibleFill(f.asText());
        }

        boolean opaqueFill() {
            JsonNode f = props.path("fill");
            double[] p = f.isTextual() ? Colours.parse(f.asText()) : null;
            return p != null && p[3] >= 0.95 && opacity >= 0.9;
        }
    }

    // ---- run ----------------------------------------------------------------------------------------------

    public static Report lint(JsonNode layer, JsonNode measured, Options options) {
        double w = measured.path("canvas").path("width").asDouble(960);
        double h = measured.path("canvas").path("height").asDouble(672);
        Run run = new Run(layer, measured, options, w, h);
        run.execute();
        return run.report();
    }

    private static final class Run {
        final Options opt;
        final double W;
        final double H;
        final double scale;
        final double extentPad;
        final List<Item> items = new ArrayList<>();
        final List<Issue> issues = new ArrayList<>();

        Run(JsonNode layer, JsonNode measured, Options opt, double w, double h) {
            this.opt = opt;
            this.W = w;
            this.H = h;
            this.scale = Math.max(CFG.global("minScale"), w / CFG.global("referenceWidth"));
            this.extentPad = CFG.global("textExtentPaddingPx");
            JsonNode defs = layer.path("sceneGraph").path("nodes");
            String rootId = layer.path("sceneGraph").path("root").asText("");
            for (JsonNode m : measured.path("nodes")) {
                String id = m.path("id").asText();
                JsonNode def = defs.path(id);
                if (def.isMissingNode() || "root".equals(def.path("type").asText())) continue;
                Item it = new Item();
                it.id = id;
                it.def = def;
                it.props = def.path("properties");
                it.type = m.path("type").asText(def.path("type").asText());
                it.kind = kindOf(it.type);
                it.rect = box(m.path("rect"));
                it.z = m.path("z").asInt();
                it.opacity = m.path("opacity").asDouble(1);
                it.visible = m.path("visible").asBoolean(true) && it.opacity > CFG.global("invisibleOpacity");
                it.topLevel = rootId.equals(def.path("parent").asText());
                it.fullBleed = it.rect.area() >= CFG.global("fullBleedShare") * W * H;
                for (JsonNode t : m.path("texts")) {
                    JsonNode bg = t.path("background");
                    it.parts.add(new Part(t.path("text").asText(""), t.path("fontSize").asDouble(0), t.path("fontFamily").asText(""), t.path("fontStyle").asText(""),
                            t.path("fill").isTextual() ? t.path("fill").asText() : null, t.path("lines").asInt(1), t.path("maxLineWidth").asDouble(0),
                            t.path("align").asText("left"), box(t.path("rect")), bg.path("luminance").asDouble(0.5), bg.path("spread").asDouble(0), bg.isObject()));
                }
                items.add(it);
            }
            items.sort(Comparator.comparingInt(i -> i.z));
        }

        private static Box box(JsonNode r) {
            return new Box(r.path("x").asDouble(), r.path("y").asDouble(), r.path("width").asDouble(), r.path("height").asDouble());
        }

        private static Kind kindOf(String type) {
            return switch (type) {
                case "text", "label" -> Kind.TEXT;
                case "line", "arrow", "freehand", "connector" -> Kind.LINE;
                case "image", "img" -> Kind.IMAGE;
                case "group" -> Kind.GROUP;
                default -> Kind.SHAPE;
            };
        }

        // tunables: names ending in Px scale with the canvas width
        double n(String rule, String name) {
            return CFG.num(rule, name);
        }

        double px(String rule, String name) {
            return CFG.num(rule, name) * scale;
        }

        String str(String rule, String name) {
            return CFG.str(rule, name);
        }

        boolean on(String rule) {
            return !opt.ignore().contains(rule);
        }

        Box ext(Part p) {
            return p.extent(extentPad);
        }

        void add(String rule, String severity, List<String> ids, String key, Map<String, Object> params, Box region, List<Map<String, Object>> updates, String adviceKey) {
            issues.add(new Issue(rule, severity, ids, key, params, region, updates == null ? List.of() : updates, adviceKey));
        }

        static Map<String, Object> p(Object... kv) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
            return m;
        }

        static Map<String, Object> update(String nodeId, Object... kv) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nodeId", nodeId);
            for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
            return m;
        }

        static long r(double d) {
            return Math.round(d);
        }

        /**
         * A coordinate for a fix that moves an object from {@code from} to {@code target}: whole pixels, rounded in the direction of travel so rounding can
         * never undo the clearance it was moved for (13.44 rounds to 14 going right, not back to 13 inside the margin); an axis that doesn't move keeps
         * its exact value so the fix doesn't nudge it by a fraction of a pixel.
         */
        static Object snap(double target, double from) {
            if (target == from) return from;
            return target > from ? (long) Math.ceil(target) : (long) Math.floor(target);
        }

        static double r1(double d) {
            return Math.round(d * 10) / 10.0;
        }

        static String snippet(String s) {
            String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
            return t.length() > 40 ? t.substring(0, 40) + "…" : t;
        }

        void execute() {
            if (on("out-of-bounds")) outOfBounds();
            if (on("text-covered")) textCovered();
            if (on("text-overlap")) textOverlap();
            if (on("text-overflow")) textOverflow();
            if (on("low-contrast")) lowContrast();
            if (on("font-too-small")) fontTooSmall();
            if (on("dangling-arrow")) danglingArrows();
            if (on("near-edge")) nearEdge();
            if (on("narrow-text")) narrowText();
            if (on("empty-text") || on("placeholder-text")) textContent();
            if (on("shape-overlap")) shapeOverlap();
            if (on("near-miss-alignment")) alignment();
            if (on("tiny-object")) tinyObjects();
            if (on("many-fonts")) manyFonts();
            if (on("dense-slide")) density();
        }

        Report report() {
            List<Issue> sorted = new ArrayList<>(issues);
            List<String> order = CFG.severityOrder();
            sorted.sort(Comparator.comparingInt((Issue i) -> order.indexOf(i.severity())).thenComparingInt(i -> RULES.indexOf(i.rule())));
            int omitted = Math.max(0, sorted.size() - MAX_ISSUES);
            return new Report((int) W, (int) H, items.size(), omitted > 0 ? sorted.subList(0, MAX_ISSUES) : sorted, omitted);
        }

        // ---- rules -----------------------------------------------------------------------------------------

        /** Where an object that sticks out of the canvas should sit instead: inside the safe margin, or flush if it is too big for a margin; null if it is bigger than the canvas. */
        List<Map<String, Object>> intoCanvas(Item it, double tol) {
            Box r = it.rect;
            if (r.width > W + tol || r.height > H + tol) return null;
            double m = opt.marginPercent() / 100.0 * Math.min(W, H);
            double nx = r.width + 2 * m <= W ? Math.max(m, Math.min(r.x, W - m - r.width)) : Math.max(0, Math.min(r.x, W - r.width));
            double ny = r.height + 2 * m <= H ? Math.max(m, Math.min(r.y, H - m - r.height)) : Math.max(0, Math.min(r.y, H - r.height));
            return List.of(update(it.id, "x", snap(nx, r.x), "y", snap(ny, r.y)));
        }

        void outOfBounds() {
            final String rule = "out-of-bounds";
            double tol = px(rule, "tolerancePx");
            for (Item it : items) {
                if (!it.visible || it.fullBleed) continue;
                Box r = it.rect;
                if (r.right() <= 0 || r.bottom() <= 0 || r.x >= W || r.y >= H) {
                    add(rule, WARNING, List.of(it.id), "lint.outOfBounds.outside", p("label", label(it)), r, it.kind == Kind.LINE ? null : intoCanvas(it, tol), "lint.outOfBounds.outsideAdvice");
                    continue;
                }
                double left = -r.x, top = -r.y, right = r.right() - W, bottom = r.bottom() - H;
                double worst = Math.max(Math.max(left, top), Math.max(right, bottom));
                if (worst <= tol) continue;
                String sev = it.kind == Kind.TEXT || it.kind == Kind.IMAGE ? ERROR : WARNING;
                List<Map<String, Object>> fix = null;
                String adviceKey = null;
                if (it.kind != Kind.LINE) {
                    fix = intoCanvas(it, tol);
                    if (fix == null) adviceKey = "lint.outOfBounds.tooBigAdvice";
                }
                add(rule, sev, List.of(it.id), "lint.outOfBounds.cutOff", p("label", label(it), "amount", r(worst)), r, fix, adviceKey);
            }
        }

        void textCovered() {
            final String rule = "text-covered";
            for (Item t : items) {
                if (!t.visible || t.kind != Kind.TEXT || t.parts.isEmpty()) continue;
                Box ext = ext(t.parts.get(0));
                if (ext.area() < 1) continue;
                for (Item c : items) {
                    if (c.z <= t.z || !c.visible || c.kind != Kind.SHAPE || !c.opaqueFill()) continue;
                    Box inter = ext.intersection(c.rect);
                    if (inter != null && inter.area() >= n(rule, "minCoveredShare") * ext.area()) {
                        add(rule, ERROR, List.of(t.id, c.id), "lint.textCovered.message", p("label", label(t), "cover", label(c)), inter, List.of(update(t.id, "toFront", true)), "lint.textCovered.advice");
                        break;
                    }
                }
            }
        }

        void textOverlap() {
            final String rule = "text-overlap";
            List<Item> texts = new ArrayList<>();
            for (Item it : items) if (it.visible && it.kind == Kind.TEXT && !it.parts.isEmpty() && ext(it.parts.get(0)).area() >= 1) texts.add(it);
            int reported = 0;
            int max = (int) n(rule, "maxReported");
            for (int i = 0; i < texts.size() && reported < max; i++) {
                for (int j = i + 1; j < texts.size() && reported < max; j++) {
                    Box a = ext(texts.get(i).parts.get(0)), b = ext(texts.get(j).parts.get(0));
                    Box inter = a.intersection(b);
                    if (inter == null) continue;
                    double minH = Math.min(a.height, b.height), minW = Math.min(a.width, b.width);
                    if (inter.height < n(rule, "minShare") * minH || inter.width < n(rule, "minShare") * minW) continue;
                    Item lower = a.y >= b.y ? texts.get(i) : texts.get(j);
                    Box lb = lower == texts.get(i) ? a : b;
                    add(rule, ERROR, List.of(texts.get(i).id, texts.get(j).id), "lint.textOverlap.message",
                            p("a", label(texts.get(i)), "b", label(texts.get(j)), "width", r(inter.width), "height", r(inter.height)), inter,
                            List.of(update(lower.id, "y", r(lb.y + inter.height + px(rule, "gapPx")))), "lint.textOverlap.advice");
                    reported++;
                }
            }
        }

        void textOverflow() {
            final String rule = "text-overflow";
            double tol = px(rule, "tolerancePx");
            for (Item t : items) {
                if (!t.visible || t.kind != Kind.TEXT || t.parts.isEmpty()) continue;
                Part part = t.parts.get(0);
                Box ext = ext(part);
                if (ext.area() < 1) continue;
                // The card is the shape the text STARTS in (its aligned edge / centre): a long line that spills out has its middle outside already.
                double ax = switch (part.align()) {
                    case "center" -> ext.x + ext.width / 2;
                    case "right" -> ext.right() - px(rule, "anchorInsetPx");
                    default -> ext.x + px(rule, "anchorInsetPx");
                };
                double ay = ext.y + Math.min(ext.height, px(rule, "anchorMaxHeightPx")) / 2;
                Item card = null;
                for (Item c : items) {
                    if (c.z >= t.z || !c.visible || c.kind != Kind.SHAPE || !c.filled() || c.fullBleed || c.rect.area() < ext.area() * n(rule, "cardMinAreaShare")) continue;
                    if (!c.rect.contains(ax, ext.y + 2) && !c.rect.contains(ax, ay)) continue;
                    if (card == null || c.rect.area() < card.rect.area()) card = c;
                }
                if (card == null) continue;
                Box c = card.rect;
                double overRight = ext.right() - c.right(), overLeft = c.x - ext.x, overBottom = ext.bottom() - c.bottom(), overTop = c.y - ext.y;
                if (Math.max(Math.max(overRight, overLeft), Math.max(overBottom, overTop)) <= tol) continue;
                List<Map<String, Object>> fix = new ArrayList<>();
                boolean sideways = overRight > tol || overLeft > tol;
                boolean vertical = overBottom > tol || overTop > tol;
                long sideAmount = r(Math.max(overRight, overLeft)), vertAmount = r(Math.max(overBottom, overTop));
                if (sideways) {
                    double room = c.right() - Math.max(ext.x, c.x) - px(rule, "paddingPx");
                    if (room > px(rule, "minFixWidthPx")) fix.add(update(t.id, "width", r(room)));
                }
                if (vertical && overBottom > tol) fix.add(update(card.id, "height", r(c.height + overBottom + px(rule, "paddingPx"))));
                String key = sideways && vertical ? "lint.textOverflow.both" : sideways ? "lint.textOverflow.sideways" : "lint.textOverflow.vertical";
                Map<String, Object> params = p("label", snippet(part.text()), "card", label(card), "fontSize", r(part.fontSize()));
                if (sideways && vertical) {
                    params.put("sideways", sideAmount);
                    params.put("vertical", vertAmount);
                } else {
                    params.put("amount", sideways ? sideAmount : vertAmount);
                }
                add(rule, ERROR, List.of(t.id, card.id), key, params, ext.union(c), fix, "lint.textOverflow.advice");
            }
        }

        void lowContrast() {
            final String rule = "low-contrast";
            for (Item it : items) {
                if (!it.visible) continue;
                for (Part part : it.parts) {
                    double[] fg = Colours.parse(part.fill());
                    if (fg == null || fg[3] < n(rule, "minTextAlpha") || !part.hasBackground() || ext(part).area() < 1) continue;
                    double ratio = Colours.contrast(Colours.luminance(fg[0], fg[1], fg[2]), part.bgLuminance());
                    boolean bold = part.style().contains("bold");
                    boolean large = part.fontSize() >= px(rule, "largeFontPx") || (bold && part.fontSize() >= px(rule, "largeBoldFontPx"));
                    double need = large ? n(rule, "largeRatio") : n(rule, "normalRatio");
                    if (ratio >= need) {
                        if (part.bgSpread() > n(rule, "busySpread") && ratio < n(rule, "busyBelowRatio")) {
                            add(rule, INFO, List.of(it.id), "lint.lowContrast.busy", p("label", snippet(part.text())), part.rect(), null, "lint.lowContrast.busyAdvice");
                        }
                        continue;
                    }
                    // the nearest colour to the text's own that reaches the required ratio (a hair over it, so rounding can't leave it short)
                    Colours.Suggestion suggestion = Colours.suggest(fg, part.bgLuminance(), need + n(rule, "suggestMarginRatio"), n(rule, "suggestStep"), str(rule, "darkColour"), str(rule, "lightColour"));
                    List<Map<String, Object>> fix = it.kind == Kind.TEXT ? List.of(update(it.id, "fill", suggestion.hex())) : null;
                    add(rule, ratio < n(rule, "errorBelowRatio") ? ERROR : WARNING, List.of(it.id), "lint.lowContrast.message",
                            p("label", snippet(part.text()), "ratio", r1(ratio), "need", need, "colour", suggestion.hex(), "better", r1(suggestion.ratio())), part.rect(), fix,
                            fix == null ? "lint.lowContrast.adviceNoFix" : "lint.lowContrast.adviceFix");
                }
            }
        }

        void fontTooSmall() {
            final String rule = "font-too-small";
            double min = opt.minFontPx() * scale;
            for (Item it : items) {
                if (!it.visible) continue;
                for (Part part : it.parts) {
                    if (part.fontSize() <= 0 || part.fontSize() >= min || part.text().isBlank()) continue;
                    add(rule, part.fontSize() < min * n(rule, "errorBelowShare") ? ERROR : WARNING, List.of(it.id), "lint.fontTooSmall.message",
                            p("label", snippet(part.text()), "size", r(part.fontSize()), "min", r(min)), part.rect(),
                            it.kind == Kind.TEXT ? List.of(update(it.id, "fontSize", (long) Math.ceil(min))) : null, null);
                }
            }
        }

        void danglingArrows() {
            final String rule = "dangling-arrow";
            double tol = px(rule, "touchPx");
            for (Item l : items) {
                if (!l.visible || l.kind != Kind.LINE || !(l.def instanceof ObjectNode node) || l.props.path("points").size() < 4) continue;
                String startHead = l.props.path("arrowStart").asText("none");
                String endHead = l.props.path("arrowEnd").asText("arrow".equals(l.type) ? "arrow" : "none");
                double[] e = SceneOps.lineEnds(node);
                for (int end = 0; end < 2; end++) {
                    if ("none".equals(end == 0 ? startHead : endHead) || (end == 0 ? startHead : endHead).isBlank()) continue;
                    double ex = e[end * 2], ey = e[end * 2 + 1];
                    Item nearest = null;
                    double best = Double.MAX_VALUE;
                    boolean touches = false;
                    for (Item o : items) {
                        if (o == l || !o.visible || o.kind == Kind.LINE || o.fullBleed) continue;
                        double d = o.rect.distanceTo(ex, ey);
                        if (d <= tol) {
                            touches = true;
                            break;
                        }
                        if (d < best) {
                            best = d;
                            nearest = o;
                        }
                    }
                    if (touches) continue;
                    double half = px(rule, "regionPx");
                    Box region = new Box(ex - half, ey - half, 2 * half, 2 * half);
                    List<Map<String, Object>> fix = null;
                    Map<String, Object> params = p("label", label(l), "x", r(ex), "y", r(ey));
                    boolean near = nearest != null && best <= px(rule, "suggestWithinPx");
                    if (near) {
                        Box nb = nearest.rect;
                        double tx = Math.max(nb.x, Math.min(ex, nb.right())), ty = Math.max(nb.y, Math.min(ey, nb.bottom()));
                        fix = List.of(end == 1 ? update(l.id, "x2", r(tx), "y2", r(ty)) : update(l.id, "x", r(tx), "y", r(ty)));
                        params.put("near", label(nearest));
                        params.put("distance", r(best));
                    }
                    // no object close enough to aim at: the alternative is to drop the arrowhead (it may be meant to point at empty space)
                    if (fix == null) fix = List.of(update(l.id, end == 1 ? "arrowEnd" : "arrowStart", "none"));
                    String key = "lint.danglingArrow." + (end == 1 ? "end" : "start") + (near ? "Near" : "");
                    add(rule, WARNING, List.of(l.id), key, params, region, fix, near ? null : "lint.danglingArrow.advice");
                }
            }
        }

        void nearEdge() {
            final String rule = "near-edge";
            double margin = opt.marginPercent() / 100.0 * Math.min(W, H);
            double tol = px(rule, "tolerancePx");
            int reported = 0;
            for (Item it : items) {
                if (reported >= (int) n(rule, "maxReported") || !it.visible || it.fullBleed || it.kind == Kind.LINE || (it.kind == Kind.SHAPE && !it.topLevel)) continue;
                Box r = it.rect;
                if (r.right() <= 0 || r.bottom() <= 0 || r.x >= W || r.y >= H) continue;
                if (-r.x > tol || -r.y > tol || r.right() - W > tol || r.bottom() - H > tol) continue;   // already reported as cut off
                boolean wide = r.width >= n(rule, "wideShare") * W, tall = r.height >= n(rule, "wideShare") * H;
                double gap = Double.MAX_VALUE;
                double dx = 0, dy = 0;
                if (!wide && r.x < margin) { gap = Math.min(gap, Math.max(0, r.x)); dx = margin - r.x; }
                else if (!wide && W - r.right() < margin) { gap = Math.min(gap, Math.max(0, W - r.right())); dx = -(margin - (W - r.right())); }
                if (!tall && r.y < margin) { gap = Math.min(gap, Math.max(0, r.y)); dy = margin - r.y; }
                else if (!tall && H - r.bottom() < margin) { gap = Math.min(gap, Math.max(0, H - r.bottom())); dy = -(margin - (H - r.bottom())); }
                if (gap == Double.MAX_VALUE) continue;
                boolean fits = r.width + 2 * margin <= W && r.height + 2 * margin <= H;
                add(rule, it.kind == Kind.TEXT ? WARNING : INFO, List.of(it.id), "lint.nearEdge.message", p("label", label(it), "gap", r(gap), "margin", r(margin)), r,
                        fits ? List.of(update(it.id, "x", snap(r.x + dx, r.x), "y", snap(r.y + dy, r.y))) : null, null);
                reported++;
            }
        }

        void narrowText() {
            final String rule = "narrow-text";
            for (Item it : items) {
                if (!it.visible || it.kind != Kind.TEXT) continue;
                for (Part part : it.parts) {
                    int words = part.text().trim().isEmpty() ? 0 : part.text().trim().split("\\s+").length;
                    if (part.lines() < n(rule, "minLines") || words < n(rule, "minWords") || part.maxLineWidth() <= 0
                            || part.maxLineWidth() >= n(rule, "widthInFontSizes") * part.fontSize()) continue;
                    add(rule, WARNING, List.of(it.id), "lint.narrowText.message", p("label", snippet(part.text()), "lines", part.lines(), "width", r(part.maxLineWidth())), part.rect(),
                            List.of(update(it.id, "width", r(Math.max(part.rect().width() * 2, n(rule, "fixWidthInFontSizes") * part.fontSize())))), "lint.narrowText.advice");
                }
            }
        }

        void textContent() {
            Pattern placeholder = Pattern.compile(str("placeholder-text", "pattern"), Pattern.CASE_INSENSITIVE);
            for (Item it : items) {
                if (it.kind != Kind.TEXT) continue;
                String text = it.props.path("text").asText("");
                if (text.isBlank()) {
                    if (on("empty-text")) add("empty-text", WARNING, List.of(it.id), "lint.emptyText.message", p("label", label(it)), it.rect, List.of(update(it.id, "remove", true)), "lint.emptyText.advice");
                } else if (on("placeholder-text") && placeholder.matcher(text.trim()).matches()) {
                    add("placeholder-text", WARNING, List.of(it.id), "lint.placeholderText.message", p("label", snippet(text)), it.rect, List.of(update(it.id, "remove", true)), "lint.placeholderText.advice");
                }
            }
        }

        void shapeOverlap() {
            final String rule = "shape-overlap";
            Set<String> boxShapes = new LinkedHashSet<>(CFG.strings(rule, "boxShapes"));
            List<Item> shapes = new ArrayList<>();
            for (Item it : items) if (it.visible && it.topLevel && it.kind == Kind.SHAPE && boxShapes.contains(it.type) && it.filled() && !it.fullBleed) shapes.add(it);
            int reported = 0;
            int max = (int) n(rule, "maxReported");
            for (int i = 0; i < shapes.size() && reported < max; i++) {
                for (int j = i + 1; j < shapes.size() && reported < max; j++) {
                    Box a = shapes.get(i).rect, b = shapes.get(j).rect;
                    Box inter = a.intersection(b);
                    if (inter == null) continue;
                    double small = Math.min(a.area(), b.area());
                    double share = inter.area() / small;
                    if (share < n(rule, "minShare") || share > n(rule, "maxShare")) continue;   // barely touching, or one sits inside the other
                    add(rule, WARNING, List.of(shapes.get(i).id, shapes.get(j).id), "lint.shapeOverlap.message",
                            p("a", label(shapes.get(i)), "b", label(shapes.get(j)), "percent", Math.round(share * 100)), inter, apart(shapes.get(j), a, px(rule, "gapPx")), "lint.shapeOverlap.advice");
                    reported++;
                }
            }
        }

        /** Moves {@code b} (the shape drawn later) just clear of {@code a} by the smallest shift that keeps it on the canvas: right, down, left, up; null if none does. */
        List<Map<String, Object>> apart(Item b, Box a, double gap) {
            Box r = b.rect;
            double[][] shifts = {{a.right() - r.x + gap, 0}, {0, a.bottom() - r.y + gap}, {-(r.right() - a.x + gap), 0}, {0, -(r.bottom() - a.y + gap)}};
            double[] best = null;
            double bestLen = Double.MAX_VALUE;
            for (double[] sh : shifts) {
                double x = r.x + sh[0], y = r.y + sh[1];
                if (x < 0 || y < 0 || x + r.width > W || y + r.height > H) continue;
                double len = Math.abs(sh[0]) + Math.abs(sh[1]);
                if (len < bestLen) {
                    bestLen = len;
                    best = sh;
                }
            }
            return best == null ? null : List.of(update(b.id, "x", r(r.x + best[0]), "y", r(r.y + best[1])));
        }

        void alignment() {
            final String rule = "near-miss-alignment";
            Set<String> boxShapes = new LinkedHashSet<>(CFG.strings("shape-overlap", "boxShapes"));
            double window = px(rule, "windowPx");
            int maxReported = (int) n(rule, "maxReported");
            List<Item> cand = new ArrayList<>();
            for (Item it : items) {
                if (!it.visible || !it.topLevel || it.fullBleed) continue;
                if (it.kind == Kind.TEXT && !it.parts.isEmpty() && !"left".equals(it.parts.get(0).align())) continue;
                if (it.kind == Kind.TEXT || it.kind == Kind.IMAGE || (it.kind == Kind.SHAPE && boxShapes.contains(it.type))) cand.add(it);
            }
            int reported = 0;
            for (int axis = 0; axis < 2 && reported < maxReported; axis++) {
                final int ax = axis;
                List<Item> sorted = new ArrayList<>(cand);
                sorted.sort(Comparator.comparingDouble(i -> ax == 0 ? i.rect.x : i.rect.y));
                int start = 0;
                while (start < sorted.size() && reported < maxReported) {
                    double base = ax == 0 ? sorted.get(start).rect.x : sorted.get(start).rect.y;
                    int end = start;
                    while (end + 1 < sorted.size() && (ax == 0 ? sorted.get(end + 1).rect.x : sorted.get(end + 1).rect.y) - base <= window) end++;
                    if (end > start) {
                        List<Item> group = sorted.subList(start, end + 1);
                        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
                        Map<Long, Integer> counts = new HashMap<>();
                        for (Item g : group) {
                            double v = ax == 0 ? g.rect.x : g.rect.y;
                            min = Math.min(min, v);
                            max = Math.max(max, v);
                            counts.merge(r(v), 1, Integer::sum);
                        }
                        if (max - min > n(rule, "epsilon") && counts.size() > 1) {
                            long target = counts.entrySet().stream().max(Map.Entry.<Long, Integer>comparingByValue().thenComparing(Map.Entry.<Long, Integer>comparingByKey().reversed())).get().getKey();
                            List<Map<String, Object>> fix = new ArrayList<>();
                            List<String> ids = new ArrayList<>();
                            for (Item g : group) {
                                ids.add(g.id);
                                double v = ax == 0 ? g.rect.x : g.rect.y;
                                if (r(v) != target) fix.add(update(g.id, ax == 0 ? "x" : "y", target));
                            }
                            add(rule, INFO, ids, ax == 0 ? "lint.alignment.left" : "lint.alignment.top", p("spread", r(max - min), "target", target), null, fix,
                                    ax == 0 ? "lint.alignment.leftAdvice" : "lint.alignment.topAdvice");
                            reported++;
                        }
                    }
                    start = end + 1;
                }
            }
        }

        void tinyObjects() {
            final String rule = "tiny-object";
            for (Item it : items) {
                if (it.kind == Kind.LINE) {
                    double sw = it.props.path("strokeWidth").asDouble(2);
                    if (it.visible && sw > 0 && sw < n(rule, "hairlineBelow")) {
                        add(rule, INFO, List.of(it.id), "lint.tinyObject.hairline", p("label", label(it), "width", sw), it.rect, List.of(update(it.id, "strokeWidth", 1)), null);
                    }
                    continue;
                }
                if (it.opacity < n(rule, "minOpacity")) {
                    add(rule, INFO, List.of(it.id), "lint.tinyObject.transparent", p("label", label(it)), it.rect, List.of(update(it.id, "remove", true)), null);
                } else if (it.visible && it.rect.width < n(rule, "smallerThan") && it.rect.height < n(rule, "smallerThan")) {
                    add(rule, INFO, List.of(it.id), "lint.tinyObject.small", p("label", label(it), "width", r(it.rect.width), "height", r(it.rect.height)), it.rect, List.of(update(it.id, "remove", true)), "lint.tinyObject.advice");
                }
            }
        }

        void manyFonts() {
            final String rule = "many-fonts";
            Set<String> families = new LinkedHashSet<>();
            Set<Long> sizes = new LinkedHashSet<>();
            for (Item it : items) {
                if (!it.visible) continue;
                for (Part part : it.parts) {
                    if (!part.text().isBlank()) {
                        families.add(part.family().replace("\"", "").split(",")[0].trim().toLowerCase(Locale.ROOT));
                        sizes.add(r(part.fontSize()));
                    }
                }
            }
            if (families.size() > n(rule, "maxFamilies")) add(rule, INFO, List.of(), "lint.manyFonts.families", p("count", families.size(), "list", String.join(", ", families)), null, null, null);
            if (sizes.size() > n(rule, "maxSizes")) add(rule, INFO, List.of(), "lint.manyFonts.sizes", p("count", sizes.size()), null, null, null);
        }

        void density() {
            final String rule = "dense-slide";
            long top = items.stream().filter(i -> i.topLevel && i.visible).count();
            int words = 0;
            for (Item it : items) {
                if (it.kind == Kind.TEXT && it.visible) {
                    String t = it.props.path("text").asText("").trim();
                    if (!t.isEmpty()) words += t.split("\\s+").length;
                }
            }
            if (top > n(rule, "maxObjects") || words > n(rule, "maxWords")) add(rule, INFO, List.of(), "lint.denseSlide.message", p("objects", top, "words", words), null, null, null);
        }

        /** What a message calls an object: its text for text, else its type and the end of its id (ids are long and the same slide has several rects). */
        String label(Item it) {
            if (it.kind == Kind.TEXT && !it.parts.isEmpty() && !it.parts.get(0).text().isBlank()) return snippet(it.parts.get(0).text());
            int keep = (int) CFG.global("labelIdSuffix");
            return it.type + " …" + (it.id.length() > keep ? it.id.substring(it.id.length() - keep) : it.id);
        }
    }
}
