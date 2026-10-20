package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The translator is a port of the editor's renderer, checked against the editor itself by the parity harness in scisketch-platform
 * (tools/lean). These tests pin the contract and the arithmetic with small fixtures, so a change is caught without that harness.
 */
class KonvaTranslatorTest {
    private static final ObjectMapper M = new ObjectMapper();

    private static JsonNode json(String s) {
        try {
            return M.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** A one-slide document: {@code nodes} is the JSON of the node objects, root first. */
    private static JsonNode doc(String nodes, String rootChildren) {
        return json("{\"layers\":[{\"id\":\"s1\",\"title\":\"T\",\"colour\":\"#FAFAFA\",\"width\":400,\"height\":300,\"sceneGraph\":{\"root\":\"root\",\"nodes\":{"
                + "\"root\":{\"id\":\"root\",\"type\":\"root\",\"children\":[" + rootChildren + "],\"properties\":{}}," + nodes + "}}}]}");
    }

    private static String node(String id, String type, String props, String children) {
        return "\"" + id + "\":{\"id\":\"" + id + "\",\"type\":\"" + type + "\",\"transform\":{\"x\":10,\"y\":20,\"rotation\":0,\"scaleX\":1,\"scaleY\":1},"
                + "\"children\":[" + children + "],\"properties\":{" + props + "}}";
    }

    private static JsonNode scene(JsonNode payload) {
        return payload.get("slides").get(0).get("stage").get("children").get(1);
    }

    // ── structure ───────────────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    void aSlideBecomesAStageWithABackgroundLayerAndASceneLayer() {
        JsonNode p = new KonvaTranslator().translate(doc(node("r1", "rect", "\"width\":50,\"height\":30,\"fill\":\"#112233\"", ""), "\"r1\""));

        assertEquals(1, p.get("lean").asInt());
        JsonNode slide = p.get("slides").get(0);
        assertEquals("s1", slide.get("id").asText());
        assertEquals("illustration", slide.get("mode").asText());
        JsonNode stage = slide.get("stage");
        assertEquals("Stage", stage.get("className").asText());
        assertEquals(400, stage.get("attrs").get("width").asInt());
        assertEquals(300, stage.get("attrs").get("height").asInt());

        JsonNode bg = stage.get("children").get(0).get("children").get(0);
        assertEquals("canvas-background", bg.get("attrs").get("name").asText());
        assertEquals("#FAFAFA", bg.get("attrs").get("fill").asText());
        assertFalse(bg.get("attrs").get("listening").asBoolean());

        JsonNode rect = scene(p).get("children").get(0);
        assertEquals("Rect", rect.get("className").asText());
        assertEquals("r1", rect.get("attrs").get("id").asText(), "the node keeps its scene-graph id (lint finds objects by it)");
        assertEquals(10, rect.get("attrs").get("x").asInt());
        assertEquals("#112233", rect.get("attrs").get("fill").asText());
        assertEquals("rect", slide.get("defs").get("r1").get("type").asText());
    }

    @Test
    void groupsKeepTheirTransformAndNesting() {
        String nodes = node("g1", "group", "\"opacity\":0.5", "\"c1\"") + "," + node("c1", "circle", "\"radius\":8,\"fill\":\"#fff\"", "");
        JsonNode p = new KonvaTranslator().translate(doc(nodes, "\"g1\""));

        JsonNode group = scene(p).get("children").get(0);
        assertEquals("Group", group.get("className").asText());
        assertEquals(0.5, group.get("attrs").get("opacity").asDouble());
        JsonNode circle = group.get("children").get(0);
        assertEquals("Circle", circle.get("className").asText());
        assertEquals(8, circle.get("attrs").get("radius").asInt());
    }

    @Test
    void aTypeTheEditorDoesNotDrawIsLeftOutAndNoted() {
        KonvaTranslator t = new KonvaTranslator();
        JsonNode p = t.translate(doc(node("x1", "sparkle", "\"fill\":\"#000\"", ""), "\"x1\""));
        assertEquals(0, scene(p).get("children").size());
        assertTrue(t.warnings().iterator().next().contains("sparkle"));
    }

    // ── fills, effects ──────────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    void aFillConfigBecomesKonvaGradientPropsAndDropsTheSolidFill() {
        String props = "\"width\":100,\"height\":50,\"fillConfig\":{\"type\":\"linear\",\"angle\":0,\"stops\":[{\"offset\":0,\"color\":\"#f00\"},{\"offset\":1,\"color\":\"#00f\"}]}";
        JsonNode attrs = scene(new KonvaTranslator().translate(doc(node("r1", "rect", props, ""), "\"r1\""))).get("children").get(0).get("attrs");
        assertEquals("linear-gradient", attrs.get("fillPriority").asText());
        assertNull(attrs.get("fill"));
        assertEquals(50.0, attrs.get("fillLinearGradientStartPoint").get("x").asDouble(), 1e-9, "a rect draws from its top-left: centre x is width/2 minus half the extent");
        // the editor reads `angle || 90`, so an angle of 0 draws as 90 degrees: the gradient runs top to bottom (start y = centre y - extent/2)
        assertEquals(-25.0, attrs.get("fillLinearGradientStartPoint").get("y").asDouble(), 1e-9);
        assertEquals(4, attrs.get("fillLinearGradientColorStops").size());
    }

    @Test
    void aShapeWithoutAFillGetsTheEditorsFallbackAndANullFillMeansNoFill() {
        JsonNode a = scene(new KonvaTranslator().translate(doc(node("r1", "rect", "\"width\":10,\"height\":10", ""), "\"r1\""))).get("children").get(0).get("attrs");
        assertEquals("#000", a.get("fill").asText());
        JsonNode b = scene(new KonvaTranslator().translate(doc(node("p1", "path", "\"pathData\":\"M0 0 L5 5\",\"fill\":null", ""), "\"p1\""))).get("children").get(0).get("attrs");
        assertNull(b.get("fill"));
    }

    @Test
    void dropShadowAndInnerShadowAreMarkedForTheLeanPageToCacheAndFilter() {
        String props = "\"width\":40,\"height\":40,\"fill\":\"#fff\",\"dropShadow\":{\"enabled\":true,\"x\":4,\"y\":6,\"blur\":8,\"color\":\"#000\"},"
                + "\"innerShadow\":{\"enabled\":true,\"x\":2,\"y\":2,\"blur\":6,\"color\":\"#123456\",\"opacity\":0.4}";
        JsonNode a = scene(new KonvaTranslator().translate(doc(node("r1", "rect", props, ""), "\"r1\""))).get("children").get(0).get("attrs");
        assertEquals(4, a.get("shadowOffsetX").asInt());
        assertEquals("InnerShadow", a.get("leanFilters").get(0).asText());
        assertEquals(2, a.get("leanCache").get("pixelRatio").asInt());
        assertEquals("#123456", a.get("innerShadowColor").asText());
        assertEquals(0.4, a.get("innerShadowOpacity").asDouble());
    }

    @Test
    void strokePositionInsideShrinksARectByTheStrokeWidth() {
        JsonNode a = scene(new KonvaTranslator().translate(doc(node("r1", "rect",
                "\"width\":100,\"height\":60,\"fill\":\"#fff\",\"stroke\":\"#000\",\"strokeWidth\":10,\"strokePosition\":\"inside\"", ""), "\"r1\""))).get("children").get(0).get("attrs");
        assertEquals(90, a.get("width").asInt());
        assertEquals(50, a.get("height").asInt());
        assertEquals(-5, a.get("offsetX").asInt());
    }

    // ── text ────────────────────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    void bulletListsAndIndentsAreBakedIntoTheText() {
        JsonNode a = scene(new KonvaTranslator().translate(doc(node("t1", "text",
                "\"text\":\"one\\ntwo\",\"fontSize\":20,\"listStyle\":\"bullet\",\"indent\":1", ""), "\"t1\""))).get("children").get(0).get("attrs");
        assertEquals("    • one\n    • two", a.get("text").asText());
        assertEquals(20, a.get("fontSize").asInt());
        assertEquals("Arial", a.get("fontFamily").asText());
    }

    @Test
    void textWithABackgroundIsAGroupWhoseRectTheLeanPageSizesFromTheMeasuredText() {
        JsonNode g = scene(new KonvaTranslator().translate(doc(node("t1", "text",
                "\"text\":\"hello\",\"fontSize\":20,\"bgFill\":\"#ff0\",\"bgPadding\":6", ""), "\"t1\""))).get("children").get(0);
        assertEquals("Group", g.get("className").asText());
        assertEquals("Rect", g.get("children").get(0).get("className").asText());
        assertEquals(6, g.get("children").get(0).get("attrs").get("leanFitText").asInt());
        assertEquals("Text", g.get("children").get(1).get("className").asText());
    }

    @Test
    void curvedTextBecomesATextPathWithTheCurveData() {
        JsonNode g = scene(new KonvaTranslator().translate(doc(node("t1", "text",
                "\"text\":\"arc\",\"fontSize\":20,\"width\":300,\"curve\":\"Circular\",\"curveAmount\":50", ""), "\"t1\""))).get("children").get(0);
        JsonNode path = g.get("children").get(0);
        assertEquals("TextPath", path.get("className").asText());
        assertTrue(path.get("attrs").get("data").asText().startsWith("M 0 20 Q 150 "));
    }

    // ── images ──────────────────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    void anImageCarriesItsPictureAndFiltersForTheLeanPageToApply() {
        JsonNode a = scene(new KonvaTranslator().translate(doc(node("i1", "image",
                "\"url\":\"data:image/png;base64,AAAA\",\"width\":80,\"height\":60,\"saturation\":150,\"grayscale\":true,\"glow\":10", ""), "\"i1\""))).get("children").get(0).get("attrs");
        assertEquals("data:image/png;base64,AAAA", a.get("url").asText());
        assertEquals(0.5, a.get("saturation").asDouble(), 1e-9);
        assertEquals(List.of("HSL", "Grayscale"), List.of(a.get("leanFilters").get(0).asText(), a.get("leanFilters").get(1).asText()));
        assertEquals(30, a.get("leanCache").get("padding").asInt(), "padding = glow + blur + 20");
        assertEquals(6, a.get("shadowBlur").asInt());
    }

    // ── lines ───────────────────────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    void anArrowIsAGroupOfALineAndAnArrowHeadPivotedOnItsCentre() {
        JsonNode g = scene(new KonvaTranslator().translate(doc(node("a1", "arrow",
                "\"points\":[0,0,100,0],\"stroke\":\"#475569\",\"strokeWidth\":4", ""), "\"a1\""))).get("children").get(0);
        assertEquals("Group", g.get("className").asText());
        assertEquals(50, g.get("attrs").get("offsetX").asInt());
        assertEquals("arrow", g.get("attrs").get("name").asText());
        JsonNode line = g.get("children").get(0);
        assertEquals("Line", line.get("className").asText());
        assertEquals(-50, line.get("attrs").get("points").get(0).asInt());
        JsonNode head = g.get("children").get(1);
        assertEquals("RegularPolygon", head.get("className").asText());
        assertEquals(3, head.get("attrs").get("sides").asInt());
        assertEquals(50, head.get("attrs").get("x").asInt());
    }

    @Test
    void aCurvedLineUsesAQuadraticControlPointAndTension() {
        JsonNode line = scene(new KonvaTranslator().translate(doc(node("l1", "line",
                "\"points\":[0,0,100,0],\"stroke\":\"#000\",\"strokeWidth\":2,\"lineType\":\"curve\"", ""), "\"l1\""))).get("children").get(0).get("children").get(0);
        assertEquals(6, line.get("attrs").get("points").size());
        assertEquals(0.35, line.get("attrs").get("tension").asDouble());
    }

    // ── input shapes and fallbacks ──────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    void anEmptyOrMetadataOnlyDocumentIsOneBlankSlideOfItsSizeAndColour() {
        JsonNode p = new KonvaTranslator().translate(json("{\"width\":640,\"height\":480,\"colour\":\"#eeeeee\"}"));
        JsonNode slide = p.get("slides").get(0);
        assertEquals(640, slide.get("width").asInt());
        assertEquals("#eeeeee", slide.get("stage").get("children").get(0).get("children").get(0).get("attrs").get("fill").asText());
        assertEquals(0, scene(p).get("children").size());
    }

    @Test
    void onlyTheRequestedSlidesAreTranslatedButASingleSlideDocumentAlwaysIs() {
        String two = "{\"layers\":[" + layer("a") + "," + layer("b") + "]}";
        JsonNode just = new KonvaTranslator().translate(json(two), Set.of("b"));
        assertEquals(1, just.get("slides").size());
        assertEquals("b", just.get("slides").get(0).get("id").asText());

        String one = "{\"layers\":[" + layer("only") + "]}";
        JsonNode lenient = new KonvaTranslator().translate(json(one), Set.of("an-id-the-last-save-does-not-have"));
        assertEquals("only", lenient.get("slides").get(0).get("id").asText());
    }

    private static String layer(String id) {
        return "{\"id\":\"" + id + "\",\"width\":100,\"height\":100,\"sceneGraph\":{\"root\":\"root\",\"nodes\":{\"root\":{\"id\":\"root\",\"type\":\"root\",\"children\":[]}}}}";
    }

    @Test
    void aSceneGraphWithoutItsRootNodeIsRefused() {
        JsonNode bad = json("{\"layers\":[{\"id\":\"s\",\"sceneGraph\":{\"root\":\"nope\",\"nodes\":{\"a\":{\"id\":\"a\",\"type\":\"rect\"}}}}]}");
        assertThrows(KonvaTranslator.UnsupportedForExportException.class, () -> new KonvaTranslator().translate(bad));
    }

    // ── posters ─────────────────────────────────────────────────────────────────────────────────────────────────────────────────

    private static JsonNode poster() {
        return json("{\"width\":2304,\"height\":1728,\"colour\":\"#F3F4F6\",\"numCols\":3,\"numRows\":2,"
                + "\"settings\":{\"gap\":72,\"headerHeight\":72},"
                + "\"layoutState\":{\"title-1\":{\"id\":\"title-1\",\"row\":0,\"col\":0,\"rowSpan\":0.3,\"colSpan\":3},"
                + "\"s1\":{\"id\":\"s1\",\"row\":0.3,\"col\":0,\"rowSpan\":1.7,\"colSpan\":1}},"
                + "\"sceneGraph\":{\"root\":\"root\",\"nodes\":{"
                + "\"root\":{\"id\":\"root\",\"type\":\"root\",\"children\":[\"title-1\",\"s1\"],\"properties\":{}},"
                + "\"title-1\":{\"id\":\"title-1\",\"type\":\"group\",\"subType\":\"title\",\"children\":[],\"properties\":{\"fillColor\":\"#0F3320\",\"contentLayoutState\":{}}},"
                + "\"s1\":{\"id\":\"s1\",\"type\":\"group\",\"subType\":\"section\",\"children\":[\"s1-header\",\"txt\"],\"properties\":{\"fillColor\":\"#fff\",\"headerColor\":\"#1A5C35\","
                + "\"contentMargin\":24,\"contentNumCols\":1,\"contentNumRows\":1,\"contentLayoutState\":{\"txt\":{\"id\":\"txt\",\"row\":0,\"col\":0,\"rowSpan\":1,\"colSpan\":1}}}},"
                + "\"s1-header\":{\"id\":\"s1-header\",\"type\":\"text\",\"subType\":\"header\",\"children\":[],\"properties\":{\"text\":\"Intro\"}},"
                + "\"txt\":{\"id\":\"txt\",\"type\":\"text\",\"subType\":\"text\",\"children\":[],\"properties\":{\"text\":\"Body\"}}"
                + "}}}");
    }

    @Test
    void posterSectionsLandWhereTheEditorsGridPutsThem() {
        JsonNode p = new KonvaTranslator().translate(poster());
        JsonNode slide = p.get("slides").get(0);
        assertEquals("poster", slide.get("mode").asText());
        JsonNode blocks = slide.get("stage").get("children").get(1).get("children");

        // the title bleeds to the canvas corner: its cell grown by the gap on three sides, and half a gap more below
        JsonNode title = blocks.get(0);
        assertEquals("selectable poster-section", title.get("attrs").get("name").asText());
        assertEquals(0, title.get("attrs").get("x").asDouble(), 1e-9);
        assertEquals(0, title.get("attrs").get("y").asDouble(), 1e-9);
        assertEquals(2304, title.get("children").get(0).get("attrs").get("width").asDouble(), 1e-6);
        assertEquals(284.4, title.get("children").get(0).get("attrs").get("height").asDouble(), 1e-6);

        // a section: x = gap + col*(colWidth+gap); y = gap + row*(rowHeight+gap)
        JsonNode section = blocks.get(1);
        assertEquals(72, section.get("attrs").get("x").asDouble(), 1e-9);
        assertEquals(320.4, section.get("attrs").get("y").asDouble(), 1e-6);
        assertEquals(672, section.get("children").get(1).get("attrs").get("width").asDouble(), 1e-6);
    }

    @Test
    void aPosterBlockHasItsHeaderAndContentPlacedInTheSectionsOwnGrid() {
        JsonNode section = new KonvaTranslator().translate(poster()).get("slides").get(0).get("stage").get("children").get(1).get("children").get(1);
        JsonNode kids = section.get("children");
        // hit rect, body rect, header rect, body outline, then the header text block and the content block
        JsonNode header = kids.get(kids.size() - 2);
        assertEquals("s1-header", header.get("attrs").get("id").asText());
        JsonNode headerText = header.get("children").get(header.get("children").size() - 1);
        assertEquals("Intro", headerText.get("attrs").get("text").asText());
        assertEquals("center", headerText.get("attrs").get("align").asText());
        JsonNode body = kids.get(kids.size() - 1);
        assertEquals("txt", body.get("attrs").get("id").asText());
        assertEquals(24, body.get("attrs").get("x").asDouble(), 1e-9, "the section's content margin is the gap inside it");
        assertNotNull(body.get("children"));
    }

    @Test
    void anEmptyPosterShowsTheEditorsAddLayoutPrompt() {
        JsonNode empty = json("{\"width\":960,\"height\":540,\"layoutState\":{},\"numCols\":1,\"numRows\":1,\"sceneGraph\":{\"root\":\"root\",\"nodes\":{\"root\":{\"id\":\"root\",\"type\":\"root\",\"children\":[]}}}}");
        JsonNode blocks = new KonvaTranslator().translate(empty).get("slides").get(0).get("stage").get("children").get(1).get("children");
        assertEquals("Group", blocks.get(0).get("className").asText());
        assertEquals("Add or drop Layout component", blocks.get(0).get("children").get(2).get("attrs").get("text").asText());
    }
}
