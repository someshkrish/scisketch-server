package com.scisketch.render.mcp.lint;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Each rule on a small synthetic slide: the scene graph says what things are, the "measurement" says where the renderer drew them. */
class SlideLintTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Builds a slide's scene graph and the matching renderer measurement. */
    private static final class Slide {
        final ObjectNode layer = JSON.createObjectNode();
        final ObjectNode nodes = JSON.createObjectNode();
        final ArrayNode rootKids = JSON.createArrayNode();
        final ArrayNode measured = JSON.createArrayNode();
        final int w;
        final int h;
        int z;

        Slide(int w, int h) {
            this.w = w;
            this.h = h;
            ObjectNode root = nodes.putObject("root");
            root.put("id", "root").put("type", "root");
            root.set("children", rootKids);
            layer.putObject("sceneGraph").put("root", "root").set("nodes", nodes);
        }

        /** A shape / image / line / group object. */
        Slide obj(String id, String type, double x, double y, double width, double height, String... props) {
            ObjectNode def = nodes.putObject(id);
            def.put("id", id).put("type", type).put("parent", "root");
            ObjectNode p = def.putObject("properties");
            for (int i = 0; i + 1 < props.length; i += 2) p.put(props[i], props[i + 1]);
            rootKids.add(id);
            ObjectNode m = measured.addObject();
            m.put("id", id).put("type", type).put("z", z++).put("visible", true).put("opacity", 1);
            rect(m.putObject("rect"), x, y, width, height);
            m.putArray("texts");
            return this;
        }

        Slide filled(String id, String type, double x, double y, double width, double height, String fill) {
            return obj(id, type, x, y, width, height, "fill", fill);
        }

        /** A text object whose single measured text part is as given. */
        Slide text(String id, String content, double x, double y, double width, double height, double fontSize, String fill, int lines, double maxLine, double bgLum) {
            return text(id, content, x, y, width, height, fontSize, fill, lines, maxLine, bgLum, "left", "Roboto");
        }

        Slide text(String id, String content, double x, double y, double width, double height, double fontSize, String fill, int lines, double maxLine, double bgLum, String align, String family) {
            obj(id, "text", x, y, width, height, "text", content, "fontSize", String.valueOf(fontSize));
            ObjectNode m = (ObjectNode) measured.get(measured.size() - 1);
            ObjectNode t = ((ArrayNode) m.get("texts")).addObject();
            t.put("text", content).put("fontSize", fontSize).put("fontFamily", family).put("fontStyle", "normal").put("align", align).put("fill", fill);
            t.put("lines", lines).put("maxLineWidth", maxLine);
            rect(t.putObject("rect"), x, y, width, height);
            t.putObject("background").put("hex", "#000000").put("luminance", bgLum).put("spread", 0.02);
            return this;
        }

        /** A straight arrow from (x1,y1) to (x2,y2), in this app's convention: node at the end, points relative. */
        Slide arrow(String id, double x1, double y1, double x2, double y2) {
            ObjectNode def = nodes.putObject(id);
            def.put("id", id).put("type", "arrow").put("parent", "root");
            def.putObject("transform").put("x", x2).put("y", y2);
            ObjectNode p = def.putObject("properties");
            p.putArray("points").add(0).add(0).add(x2 - x1).add(y2 - y1);
            p.put("arrowEnd", "arrow");
            rootKids.add(id);
            ObjectNode m = measured.addObject();
            m.put("id", id).put("type", "arrow").put("z", z++).put("visible", true).put("opacity", 1);
            rect(m.putObject("rect"), Math.min(x1, x2), Math.min(y1, y2), Math.abs(x2 - x1), Math.abs(y2 - y1) + 1);
            m.putArray("texts");
            return this;
        }

        private static void rect(ObjectNode r, double x, double y, double width, double height) {
            r.put("x", x).put("y", y).put("width", width).put("height", height);
        }

        SlideLint.Report lint() {
            return lint(SlideLint.Options.defaults());
        }

        SlideLint.Report lint(SlideLint.Options options) {
            ObjectNode m = JSON.createObjectNode();
            m.putObject("canvas").put("width", w).put("height", h);
            m.set("nodes", measured);
            return SlideLint.lint(layer, m, options);
        }
    }

    private static List<String> rules(SlideLint.Report r) {
        return r.issues().stream().map(SlideLint.Issue::rule).collect(Collectors.toList());
    }

    private static SlideLint.Issue only(SlideLint.Report r, String rule) {
        List<SlideLint.Issue> found = r.issues().stream().filter(i -> i.rule().equals(rule)).toList();
        assertEquals(1, found.size(), rule + " in " + rules(r));
        return found.get(0);
    }

    private static double ratio(String hex, double bgLuminance) {
        double[] c = Colours.parse(hex);
        return Colours.contrast(Colours.luminance(c[0], c[1], c[2]), bgLuminance);
    }

    private static Slide slide() {
        return new Slide(960, 672);
    }

    @Test
    void aWellBuiltSlideHasNoIssues() {
        Slide s = slide()
                .filled("card", "rect", 100, 200, 300, 160, "#CFE8DC")
                .text("title", "Results at a glance", 100, 60, 700, 50, 40, "#111827", 1, 420, 1.0)
                .text("body", "Growth doubled in treated cells", 120, 220, 260, 60, 20, "#111827", 2, 240, 0.74)
                .filled("card2", "rect", 560, 200, 300, 160, "#CFE8DC")
                .arrow("arrow", 400, 280, 560, 280);
        SlideLint.Report r = s.lint();
        assertEquals(List.of(), rules(r));
        assertEquals(6, r.objects() + 1);
        assertEquals(960, r.width());
    }

    @Test
    void anObjectCutByTheCanvasEdgeIsAnErrorWithAFixAndAParkedOneIsAWarning() {
        Slide s = slide().text("t", "Cut off title text", -40, 60, 400, 40, 28, "#111827", 1, 300, 1.0)
                .filled("parked", "rect", -3000, 20, 100, 50, "#FF0000");
        SlideLint.Report r = s.lint();
        List<SlideLint.Issue> oob = r.issues().stream().filter(i -> i.rule().equals("out-of-bounds")).toList();
        assertEquals(2, oob.size());
        SlideLint.Issue cut = oob.stream().filter(i -> i.nodeIds().contains("t")).findFirst().orElseThrow();
        assertEquals(SlideLint.ERROR, cut.severity());
        assertEquals(14L, cut.updates().get(0).get("x"), "back inside the 2% margin (13.44 rounds away from the edge), not flush with it");
        assertEquals(60.0, cut.updates().get(0).get("y"), "an axis that does not move keeps its exact value");
        assertEquals(SlideLint.WARNING, oob.stream().filter(i -> i.nodeIds().contains("parked")).findFirst().orElseThrow().severity());
    }

    @Test
    void aFullBleedBackgroundIsNotFlaggedAndTextTooCloseToTheEdgeIsAskedToMoveIn() {
        Slide s = slide().filled("bg", "rect", -2, -2, 964, 676, "#102030")
                .text("t", "Hugging the left edge", 4, 100, 300, 30, 20, "#FFFFFF", 1, 200, 0.01);
        SlideLint.Report r = s.lint();
        assertEquals(List.of("near-edge"), rules(r));
        assertEquals(4L, r.issues().get(0).params().get("gap"));
        assertEquals(14L, r.issues().get(0).updates().get(0).get("x"));     // 2% of 672 px = 13.44, rounded away from the edge
        assertEquals(0, s.lint(new SlideLint.Options(2.0, 12.0, Set.of("near-edge"))).issues().size(), "can be switched off");
    }

    @Test
    void overlappingTextAndTextCoveredByAShapeAreErrors() {
        Slide a = slide().text("a", "First heading line", 100, 100, 400, 40, 28, "#111827", 1, 300, 1.0)
                .text("b", "Second heading line", 120, 115, 400, 40, 28, "#111827", 1, 320, 1.0);
        SlideLint.Issue overlap = only(a.lint(), "text-overlap");
        assertEquals(SlideLint.ERROR, overlap.severity());
        assertEquals("b", overlap.updates().get(0).get("nodeId"));          // the lower one moves down
        assertEquals(144L, overlap.updates().get(0).get("y"), "moved just below the other (140) plus a small gap");

        Slide b = slide().text("t", "Hidden label", 100, 100, 200, 30, 20, "#111827", 1, 120, 1.0)
                .filled("cover", "rect", 80, 90, 260, 60, "#224466");
        SlideLint.Issue covered = only(b.lint(), "text-covered");
        assertEquals(List.of("t", "cover"), covered.nodeIds());
        assertEquals("lint.textCovered.advice", covered.adviceKey());

        Slide ok = slide().filled("card", "rect", 80, 90, 260, 60, "#224466").text("t", "On top label", 100, 100, 200, 30, 20, "#FFFFFF", 1, 120, 0.05);
        assertFalse(rules(ok.lint()).contains("text-covered"), "text drawn after the shape is fine");
    }

    @Test
    void textSpillingOutOfItsCardIsAnErrorWithTheCardOrWidthFix() {
        Slide below = slide().filled("card", "rect", 100, 100, 200, 80, "#E8F1F2")
                .text("t", "Body copy that wraps onto many lines and falls out of the card", 110, 110, 180, 120, 18, "#111827", 6, 170, 0.85);
        SlideLint.Issue o = only(below.lint(), "text-overflow");
        assertEquals(SlideLint.ERROR, o.severity());
        assertEquals("card", o.updates().get(0).get("nodeId"));
        assertEquals("height", o.updates().get(0).keySet().stream().filter(k -> !k.equals("nodeId")).findFirst().orElseThrow());
        assertEquals(80L + 50 + 8, o.updates().get(0).get("height"));      // 230 - 180 = 50 over, plus breathing room

        Slide wide = slide().filled("card", "rect", 100, 100, 200, 80, "#E8F1F2")
                .text("t", "A single long line of text that is wider than its card", 110, 120, 400, 24, 18, "#111827", 1, 380, 0.85);
        SlideLint.Issue side = only(wide.lint(), "text-overflow");
        assertEquals("t", side.updates().get(0).get("nodeId"));
        assertEquals(182L, side.updates().get(0).get("width"));            // card right (300) - text x (110) - 8

        Slide fits = slide().filled("card", "rect", 100, 100, 200, 80, "#E8F1F2").text("t", "Short", 110, 120, 180, 24, 18, "#111827", 1, 60, 0.85);
        assertFalse(rules(fits.lint()).contains("text-overflow"));
        // a text box wider than its short text is not an overflow: only the glyphs count
        Slide boxWide = slide().filled("card", "rect", 100, 100, 200, 80, "#E8F1F2").text("t", "Short", 110, 120, 400, 24, 18, "#111827", 1, 60, 0.85);
        assertFalse(rules(boxWide.lint()).contains("text-overflow"));
    }

    @Test
    void lowContrastIsMeasuredAgainstTheColourBehindTheTextAndSuggestsABetterOne() {
        // the suggestion is the nearest colour of the text's own hue that reaches the ratio, not just black or white
        SlideLint.Issue bad = only(slide().text("t", "Pale grey on white", 100, 100, 300, 30, 20, "#CCCCCC", 1, 200, 1.0).lint(), "low-contrast");
        assertEquals(SlideLint.ERROR, bad.severity());
        String grey = (String) bad.updates().get(0).get("fill");
        assertTrue(ratio(grey, 1.0) >= 4.6 && ratio(grey, 1.0) < 4.8, "just over the 4.5 needed, not pure black: " + grey);
        assertEquals(grey.substring(1, 3), grey.substring(3, 5), "a grey stays a grey");

        SlideLint.Issue darkBg = only(slide().text("t", "Dark text on navy", 100, 100, 300, 30, 20, "#334155", 1, 200, 0.02).lint(), "low-contrast");
        String lifted = (String) darkBg.updates().get(0).get("fill");
        assertTrue(ratio(lifted, 0.02) >= 4.6, lifted);
        double[] was = Colours.parse("#334155"), now = Colours.parse(lifted);
        assertTrue(now[0] > was[0] && now[2] > now[0], "lighter slate, still bluish: " + lifted);
        assertEquals(lifted, Colours.suggest(was, 0.02, 4.6, 0.005, "#111827", "#FFFFFF").hex());

        // 4.54:1 passes for body text; the same grey that fails at 14 px passes as large text at 28 px (needs only 3:1)
        assertEquals(List.of(), rules(slide().text("t", "Mid grey", 100, 100, 300, 30, 20, "#767676", 1, 200, 1.0).lint()));
        SlideLint.Report mid = slide().text("t", "Grey", 100, 100, 300, 30, 14, "#949494", 1, 100, 1.0).lint();
        assertEquals(SlideLint.WARNING, only(mid, "low-contrast").severity());
        assertEquals(List.of(), rules(slide().text("t", "Grey", 100, 100, 300, 40, 28, "#949494", 1, 100, 1.0).lint()));
    }

    @Test
    void tinyFontsAreFlaggedRelativeToTheCanvasSize() {
        assertEquals(SlideLint.ERROR, only(slide().text("t", "Fine print", 100, 100, 200, 14, 7, "#111827", 1, 80, 1.0).lint(), "font-too-small").severity());
        assertEquals(SlideLint.WARNING, only(slide().text("t", "Fine print", 100, 100, 200, 14, 11, "#111827", 1, 80, 1.0).lint(), "font-too-small").severity());
        assertEquals(List.of(), rules(slide().text("t", "Fine print", 100, 100, 200, 14, 12, "#111827", 1, 80, 1.0).lint()));
        // on a 1920 px slide 12 px is half the readable size
        assertEquals(SlideLint.ERROR, only(new Slide(1920, 1080).text("t", "Fine print", 200, 200, 300, 20, 12, "#111827", 1, 100, 1.0).lint(), "font-too-small").severity());
        assertEquals(List.of(), rules(new Slide(1920, 1080).text("t", "Fine print", 200, 200, 300, 40, 26, "#111827", 1, 100, 1.0).lint()));
    }

    @Test
    void anArrowThatTouchesNothingIsAimedAtTheNearestObject() {
        Slide s = slide().filled("a", "rect", 100, 200, 120, 80, "#CFE8DC").filled("b", "rect", 500, 200, 120, 80, "#CFE8DC")
                .arrow("ok", 220, 240, 500, 240).arrow("lost", 100, 400, 440, 240);
        SlideLint.Issue lost = only(s.lint(), "dangling-arrow");
        assertEquals(List.of("lost"), lost.nodeIds());
        assertEquals(500L, lost.updates().get(0).get("x2"));                // nearest point of b: (500, 240)
        assertEquals(240L, lost.updates().get(0).get("y2"));
        assertFalse(s.lint().issues().stream().anyMatch(i -> i.nodeIds().contains("ok") && i.rule().equals("dangling-arrow")));
    }

    @Test
    void narrowColumnsEmptyAndPlaceholderTextAreFound() {
        SlideLint.Issue narrow = only(slide().text("t", "A long sentence squeezed into a tiny box", 100, 100, 50, 200, 20, "#111827", 7, 45, 1.0).lint(), "narrow-text");
        assertEquals("t", narrow.updates().get(0).get("nodeId"));

        Slide s = slide().text("e", "  ", 100, 100, 100, 20, 20, "#111827", 1, 0, 1.0).text("p", "HEADER", 100, 200, 120, 24, 20, "#111827", 1, 80, 1.0)
                .text("ok", "Real content here", 100, 300, 200, 24, 20, "#111827", 1, 150, 1.0);
        SlideLint.Report r = s.lint();
        assertEquals("e", only(r, "empty-text").nodeIds().get(0));
        assertEquals("p", only(r, "placeholder-text").nodeIds().get(0));
    }

    @Test
    void partlyOverlappingBoxesAreWarnedButNestedOnesAreNot() {
        assertEquals(SlideLint.WARNING, only(slide().filled("a", "rect", 100, 100, 200, 100, "#CFE8DC").filled("b", "rect", 250, 150, 200, 100, "#E8D5CF").lint(), "shape-overlap").severity());
        assertEquals(List.of(), rules(slide().filled("a", "rect", 100, 100, 300, 200, "#CFE8DC").filled("b", "rect", 150, 150, 100, 60, "#E8D5CF").lint()), "a box inside a box is a design");
        assertEquals(List.of(), rules(slide().filled("a", "rect", 100, 100, 200, 100, "#CFE8DC").filled("b", "rect", 400, 150, 200, 100, "#E8D5CF").lint()));
    }

    @Test
    void almostAlignedEdgesGetOneSharedValue() {
        Slide s = slide().filled("a", "rect", 100, 100, 150, 100, "#CFE8DC").filled("b", "rect", 100, 250, 150, 100, "#CFE8DC").filled("c", "rect", 102, 400, 150, 100, "#CFE8DC");
        SlideLint.Issue i = only(s.lint(), "near-miss-alignment");
        assertEquals(SlideLint.INFO, i.severity());
        assertEquals(1, i.updates().size());
        assertEquals("c", i.updates().get(0).get("nodeId"));
        assertEquals(100L, i.updates().get(0).get("x"));
        // exactly aligned or clearly different: nothing to report
        assertEquals(List.of(), rules(slide().filled("a", "rect", 100, 100, 150, 100, "#CFE8DC").filled("b", "rect", 100, 250, 150, 100, "#CFE8DC").filled("c", "rect", 160, 400, 150, 100, "#CFE8DC").lint()));
    }

    @Test
    void styleAndDensityAreInformationOnly() {
        Slide s = slide().text("a", "One", 100, 100, 100, 20, 20, "#111827", 1, 40, 1.0, "left", "Roboto").text("b", "Two", 100, 140, 100, 20, 20, "#111827", 1, 40, 1.0, "left", "Arial")
                .text("c", "Three", 100, 180, 100, 20, 20, "#111827", 1, 40, 1.0, "left", "Georgia").text("d", "Four", 100, 220, 100, 20, 20, "#111827", 1, 40, 1.0, "left", "Courier");
        SlideLint.Issue fonts = only(s.lint(), "many-fonts");
        assertEquals(SlideLint.INFO, fonts.severity());
        assertEquals("lint.manyFonts.families", fonts.key());
        assertEquals(4, fonts.params().get("count"));
    }

    @Test
    void issuesAreOrderedBySeverityAndTheRunCanBeCappedAndFiltered() {
        Slide s = slide().text("t", "Pale text", 100, 100, 200, 24, 20, "#DDDDDD", 1, 100, 1.0).text("e", "", 100, 200, 100, 20, 20, "#111827", 1, 0, 1.0)
                .filled("a", "rect", 100, 300, 150, 100, "#CFE8DC").filled("c", "rect", 102, 450, 150, 100, "#CFE8DC");
        SlideLint.Report r = s.lint();
        List<String> severities = r.issues().stream().map(SlideLint.Issue::severity).toList();
        assertEquals(severities.stream().sorted(java.util.Comparator.comparingInt(x -> x.equals("error") ? 0 : x.equals("warning") ? 1 : 2)).toList(), severities);
        assertEquals(1, r.count(SlideLint.ERROR));
        assertTrue(rules(s.lint(new SlideLint.Options(2.0, 12.0, Set.of("low-contrast", "empty-text", "near-miss-alignment")))).isEmpty());

        Slide many = slide();
        for (int i = 0; i < 80; i++) many.text("t" + i, "", 20 + (i % 10) * 90, 20 + (i / 10) * 70, 80, 20, 20, "#111827", 1, 0, 1.0);
        SlideLint.Report big = many.lint();
        assertEquals(SlideLint.MAX_ISSUES, big.issues().size());
        assertEquals(21, big.omitted(), "80 empty texts + the density note, minus the 60 kept");
    }

    @Test
    void everyFixableRuleOffersAFixTheEditorCanApply() {
        // covered text: bring it to the front
        SlideLint.Issue covered = only(slide().text("t", "Hidden label", 100, 100, 200, 30, 20, "#111827", 1, 120, 1.0).filled("cover", "rect", 80, 90, 260, 60, "#224466").lint(), "text-covered");
        assertEquals(java.util.Map.of("nodeId", "t", "toFront", true), covered.updates().get(0));

        // an arrow with nothing near its head: drop the arrowhead (an arrow with something near it is re-aimed instead)
        SlideLint.Issue far = only(slide().arrow("far", 100, 600, 700, 640).lint(), "dangling-arrow");
        assertEquals(java.util.Map.of("nodeId", "far", "arrowEnd", "none"), far.updates().get(0));

        // empty text, placeholder text and tiny leftovers: delete
        SlideLint.Report junk = slide().text("e", "  ", 100, 100, 100, 20, 20, "#111827", 1, 0, 1.0).text("p", "HEADER", 100, 200, 120, 24, 20, "#111827", 1, 80, 1.0).lint();
        assertEquals(java.util.Map.of("nodeId", "e", "remove", true), only(junk, "empty-text").updates().get(0));
        assertEquals(java.util.Map.of("nodeId", "p", "remove", true), only(junk, "placeholder-text").updates().get(0));

        // a shape entirely off the canvas comes back inside the margin; one that is bigger than the canvas has no such fix
        SlideLint.Issue parked = only(slide().filled("parked", "rect", -3000, 20, 100, 50, "#FF0000").lint(), "out-of-bounds");
        assertEquals(14L, parked.updates().get(0).get("x"));
        assertEquals(List.of(), only(slide().filled("huge", "rect", 100, -100, 100, 1000, "#FF0000").lint(), "out-of-bounds").updates());

        // partly overlapping boxes: the later one moves clear by the smallest shift that stays on the canvas
        SlideLint.Issue overlap = only(slide().filled("a", "rect", 100, 100, 200, 100, "#CFE8DC").filled("b", "rect", 250, 150, 200, 100, "#E8D5CF").lint(), "shape-overlap");
        assertEquals("b", overlap.updates().get(0).get("nodeId"));
        assertEquals(308L, overlap.updates().get(0).get("x"), "right by 50 + 8 gap; down is the same length and loses the tie");
        assertEquals(150L, overlap.updates().get(0).get("y"));
    }

    @Test
    void aFixNeverLeavesTheProblemItFixedSoRescanningAfterwardsIsQuiet() {
        // near each of the four edges, and cut off by each: apply the fix by moving the object where it says, and lint again
        double[][] spots = {{10, 300, 100, 40}, {850, 300, 100, 40}, {400, 8, 100, 40}, {400, 625, 100, 40}, {-30, 300, 100, 40}, {910, 300, 100, 40}, {400, -20, 100, 40}, {400, 650, 100, 40}};
        for (double[] sp : spots) {
            SlideLint.Report before = slide().text("t", "Edge text", sp[0], sp[1], sp[2], sp[3], 20, "#111827", 1, 80, 1.0).lint();
            SlideLint.Issue issue = before.issues().stream().filter(i -> i.rule().equals("near-edge") || i.rule().equals("out-of-bounds")).findFirst().orElseThrow();
            double nx = ((Number) issue.updates().get(0).get("x")).doubleValue(), ny = ((Number) issue.updates().get(0).get("y")).doubleValue();
            SlideLint.Report after = slide().text("t", "Edge text", nx, ny, sp[2], sp[3], 20, "#111827", 1, 80, 1.0).lint();
            assertEquals(List.of(), rules(after), "after fixing " + issue.rule() + " at " + sp[0] + "," + sp[1] + " -> " + nx + "," + ny);
        }
    }

    @Test
    void invisibleObjectsAndAnEmptySlideAreHandled() {
        assertEquals(List.of(), rules(slide().lint()));
        Slide s = slide();
        s.obj("ghost", "rect", 100, 100, 100, 100, "fill", "#FF0000");
        ((ObjectNode) s.measured.get(0)).put("opacity", 0.0);
        assertEquals(List.of("tiny-object"), rules(s.lint()));
    }
}
