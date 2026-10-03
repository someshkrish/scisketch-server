package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.McpToolException;
import com.scisketch.render.service.PosterLayoutService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PosterOpsTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final PosterOps ops = new PosterOps(new PosterLayoutService(), JSON);
    private ObjectNode doc;

    @BeforeEach
    void setUp() throws Exception {
        // what POST /sketch/v1/create stores for a new poster: only a stub
        doc = (ObjectNode) JSON.readTree("{\"id\":\"p1\",\"name\":\"My poster\",\"version\":\"2.0\",\"colour\":\"#FFFFFF\",\"width\":800,\"height\":600,"
                + "\"metadata\":{\"createdBy\":\"u1\"}}");
        ops.bootstrap(doc);
    }

    private JsonNode nodes() { return doc.at("/sceneGraph/nodes"); }

    private JsonNode cell(String id) { return doc.at("/layoutState/" + id); }

    private String section(String header, String placement, String nextTo) {
        return (String) ops.addSection(doc, "section", header, placement, nextTo).get("sectionId");
    }

    // ---- bootstrap ------------------------------------------------------------------------------------------

    @Test
    void aStubPosterBecomesTheEditorsDefaultState() {
        assertEquals("root", doc.at("/sceneGraph/root").asText());
        assertEquals("root", nodes().at("/root/type").asText());
        assertEquals(4608, doc.get("width").asInt(), "48in at 96dpi replaces the stub's placeholder size");
        assertEquals(3456, doc.get("height").asInt());
        assertEquals(1, doc.get("numCols").asInt());
        assertEquals(72, doc.at("/settings/headerHeight").asInt());
        assertEquals(24, doc.at("/settings/contentMargin").asInt());
        assertTrue(doc.get("layoutState").isObject() && doc.get("layoutState").isEmpty());
        assertEquals("u1", doc.at("/metadata/createdBy").asText(), "other stub fields are kept");
    }

    @Test
    void aPlaceholderTemplatePosterLosesItsEmptyIllustrationArraysSoItRenders() throws Exception {
        // published placeholder templates are stored as an illustration-shaped stub; the renderer treats any layers/slides array as "illustration"
        ObjectNode fromTemplate = (ObjectNode) JSON.readTree("{\"name\":\"Classic Landscape\",\"layers\":[],\"slides\":[]}");
        ops.bootstrap(fromTemplate);
        assertFalse(fromTemplate.has("layers"));
        assertFalse(fromTemplate.has("slides"));
        assertTrue(fromTemplate.at("/sceneGraph/nodes/root").isObject());
        // a poster is never given real slides to lose: non-empty arrays are not touched
        ObjectNode keeps = (ObjectNode) JSON.readTree("{\"layers\":[{\"id\":\"s1\"}]}");
        PosterOps.dropStrayLayers(keeps);
        assertTrue(keeps.has("layers"));
    }

    @Test
    void bootstrapLeavesAnExistingPosterAlone() {
        ops.addSection(doc, "section", "A", "bottom", null);
        String before = doc.toString();
        ops.bootstrap(doc);
        assertEquals(before, doc.toString());
        assertEquals(4608, doc.get("width").asInt());
    }

    // ---- sections: scene graph ---------------------------------------------------------------------------------

    @Test
    void aSectionIsAGroupWithAThemedHeaderChildAndAGridCell() {
        Map<String, Object> r = ops.addSection(doc, "section", "Introduction", "bottom", null);
        String id = (String) r.get("sectionId");
        assertTrue(id.startsWith("section-"));
        assertEquals(id + "-header", r.get("headerId"));

        JsonNode s = nodes().get(id);
        assertEquals("group", s.get("type").asText());
        assertEquals("section", s.get("subType").asText());
        assertEquals("root", s.get("parent").asText());
        assertEquals(id + "-header", s.at("/children/0").asText());
        assertEquals("#FFFFFF", s.at("/properties/fillColor").asText());
        assertEquals("#1A5C35", s.at("/properties/headerColor").asText(), "Forest Green is the default theme");
        assertEquals("#FFFFFF", s.at("/properties/headerTextColor").asText());
        assertEquals(72, s.at("/properties/headerHeight").asInt());
        assertEquals(24, s.at("/properties/contentMargin").asInt());
        assertEquals(0, s.at("/transform/x").asInt(), "sections are positioned by layoutState, not by transform");

        JsonNode h = nodes().get(id + "-header");
        assertEquals("text", h.get("type").asText());
        assertEquals("header", h.get("subType").asText());
        assertEquals(id, h.get("parent").asText());
        assertEquals("Introduction", h.at("/properties/text").asText());
        assertEquals("Roboto", h.at("/properties/fontFamily").asText());
        assertEquals(48, h.at("/properties/fontSize").asInt());
        assertEquals("center", h.at("/properties/textAlign").asText());
        assertEquals(id, nodes().at("/root/children/0").asText());
    }

    @Test
    void theHeaderDefaultsAndThemeChoiceFollowTheEditor() {
        String a = (String) ops.addSection(doc, "section", null, "bottom", null).get("sectionId");
        assertEquals("HEADER", nodes().get(a + "-header").at("/properties/text").asText());
        ((ObjectNode) doc.get("settings")).put("themeName", "Navy Blue");
        String b = section("B", "bottom", null);
        assertEquals("#1A4CC8", nodes().at("/" + b + "/properties/headerColor").asText());
    }

    // ---- sections: layout --------------------------------------------------------------------------------------------

    @Test
    void theFirstSectionFillsTheGridAndBandsStackAroundIt() {
        String a = section("A", "bottom", null);
        assertEquals(0, cell(a).get("row").asInt());
        assertEquals(0, cell(a).get("col").asInt());
        assertEquals(1, cell(a).get("rowSpan").asInt());
        assertEquals(1, cell(a).get("colSpan").asInt());
        assertEquals(1, doc.get("numRows").asInt());

        String b = section("B", "bottom", null);   // a full-width band below
        assertEquals(1, cell(b).get("row").asInt());
        assertEquals(1, cell(b).get("colSpan").asInt());
        assertEquals(2, doc.get("numRows").asInt());

        String c = section("C", "right", null);    // a full-height column on the right
        assertEquals(1, cell(c).get("col").asInt());
        assertEquals(2, cell(c).get("rowSpan").asInt());
        assertEquals(2, doc.get("numCols").asInt());
    }

    @Test
    void nextToSplitsTheTargetInHalf() {
        String a = section("A", "bottom", null);
        String b = ops.addSection(doc, "section", "B", "right", a).get("sectionId").toString();
        assertEquals(0.5, cell(a).get("colSpan").asDouble());
        assertEquals(0.5, cell(b).get("colSpan").asDouble());
        assertEquals(0.5, cell(b).get("col").asDouble(), "the new section takes the right half");
        assertEquals(0.0, cell(a).get("col").asDouble());

        String c = ops.addSection(doc, "section", "C", "left", a).get("sectionId").toString();
        assertEquals(0.0, cell(c).get("col").asDouble(), "left half of A");
        assertEquals(0.25, cell(c).get("colSpan").asDouble());
    }

    @Test
    void nextToMustNameAnExistingTopLevelSection() {
        section("A", "bottom", null);
        assertThrows(McpToolException.class, () -> ops.addSection(doc, "section", "B", "right", "nope"));
        assertThrows(McpToolException.class, () -> ops.addSection(doc, "section", "B", "right", "root"));
    }

    @Test
    void theTitleBannerGoesOnTopShiftsEverythingDownAndIsUnique() {
        String a = section("A", "bottom", null);
        Map<String, Object> t = ops.addSection(doc, "title", null, "bottom", null);
        String title = (String) t.get("sectionId");
        assertFalse(t.containsKey("headerId"), "a title banner has no header child");
        assertEquals(0, cell(title).get("row").asInt());
        assertEquals(0.3, cell(title).get("rowSpan").asDouble(), 1e-9, "a slim banner (15% of a 2-row grid), not a whole row");
        assertEquals(0.3, cell(a).get("row").asDouble(), 1e-9, "existing sections moved down below the banner");
        assertEquals(1.7, cell(a).get("rowSpan").asDouble(), 1e-9, "and grew to fill the rest: banner + body still tile all 2 rows");
        assertEquals(2, doc.get("numRows").asInt());
        assertEquals(0, nodes().get(title).get("children").size());
        assertEquals("#0F3320", nodes().at("/" + title + "/properties/fillColor").asText(), "banner colour of the theme");
        assertThrows(McpToolException.class, () -> ops.addSection(doc, "title", null, "bottom", null));
    }

    @Test
    void theBannerShareKeepsAnExactTilingWithSeveralBodyRows() {
        section("A", "bottom", null);
        section("B", "bottom", null);
        section("C", "bottom", null);   // 3 body rows
        String title = (String) ops.addSection(doc, "title", null, "bottom", null).get("sectionId");
        double sum = 0;
        double expectedRow = 0;
        for (String id : new String[] {title, nodes().at("/root/children/0").asText(), nodes().at("/root/children/1").asText(), nodes().at("/root/children/2").asText()}) {
            assertEquals(expectedRow, cell(id).get("row").asDouble(), 1e-6, id + " starts where the previous one ended");
            expectedRow += cell(id).get("rowSpan").asDouble();
            sum += cell(id).get("rowSpan").asDouble();
        }
        assertEquals(doc.get("numRows").asInt(), sum, 1e-6, "no gap, no overlap");
        assertEquals(0.6, cell(title).get("rowSpan").asDouble(), 1e-9);
    }

    @Test
    void aTitleOnAnEmptyPosterKeepsItsWholeRow() {
        String title = (String) ops.addSection(doc, "title", null, "bottom", null).get("sectionId");
        assertEquals(1.0, cell(title).get("rowSpan").asDouble(), 1e-9);
        assertEquals(1, doc.get("numRows").asInt());
    }

    @Test
    void textInsideTheBannerUsesItsContrastColourCentredAndLarge() {
        String title = (String) ops.addSection(doc, "title", null, "bottom", null).get("sectionId");
        String t = (String) ops.addText(doc, title, "text", "A quantitative model").get("blockId");
        JsonNode p = nodes().get(t).get("properties");
        assertEquals("#FFFFFF", p.get("textColor").asText(), "black text would be invisible on the dark banner");
        assertEquals("center", p.get("textAlign").asText());
        assertEquals(96, p.get("fontSize").asInt());
        String s = section("Body", "bottom", null);
        String body = (String) ops.addText(doc, s, "text", "plain").get("blockId");
        assertEquals("#000000", nodes().get(body).at("/properties/textColor").asText(), "ordinary sections keep the default");
    }

    @Test
    void aSectionCountCapStopsRunawayPosters() {
        for (int i = 0; i < PosterOps.MAX_SECTIONS; i++) section("S" + i, "bottom", null);
        assertThrows(McpToolException.class, () -> section("one too many", "bottom", null));
    }

    // ---- content ---------------------------------------------------------------------------------------------------------

    @Test
    void textBlocksStackInsideASectionWithTheirOwnLayout() {
        String s = section("Methods", "bottom", null);
        String t1 = (String) ops.addText(doc, s, "text", "First paragraph.").get("blockId");
        String t2 = (String) ops.addText(doc, s, "text", "Second paragraph.").get("blockId");

        JsonNode block = nodes().get(t1);
        assertEquals("text", block.get("type").asText());
        assertEquals("text", block.get("subType").asText());
        assertEquals(s, block.get("parent").asText());
        assertEquals("First paragraph.", block.at("/properties/text").asText());
        assertEquals("justify", block.at("/properties/textAlign").asText());
        assertEquals(30, block.at("/properties/fontSize").asInt());

        JsonNode sec = nodes().get(s);
        assertEquals(s + "-header", sec.at("/children/0").asText(), "the header stays first");
        assertEquals(t1, sec.at("/children/1").asText());
        assertEquals(t2, sec.at("/children/2").asText());
        JsonNode cl = sec.at("/properties/contentLayoutState");
        assertEquals(0, cl.at("/" + t1 + "/row").asInt());
        assertEquals(1, cl.at("/" + t2 + "/row").asInt(), "the second block is stacked below the first");
        assertEquals(2, sec.at("/properties/contentNumRows").asInt());
        assertEquals("Methods", nodes().get(s + "-header").at("/properties/text").asText());
    }

    @Test
    void captionsAndTitleBannersCanHoldText() {
        String s = section("S", "bottom", null);
        String c = (String) ops.addText(doc, s, "caption", "Figure 1.").get("blockId");
        assertEquals("caption", nodes().get(c).get("subType").asText());
        assertEquals(24, nodes().get(c).at("/properties/fontSize").asInt());
        String title = (String) ops.addSection(doc, "title", null, "bottom", null).get("sectionId");
        ops.addText(doc, title, "text", "Authors and affiliations");
        assertEquals(1, nodes().get(title).get("children").size());
    }

    @Test
    void textCanOnlyGoIntoSectionsAndTitles() {
        String s = section("S", "bottom", null);
        assertThrows(McpToolException.class, () -> ops.addText(doc, s + "-header", "text", "x"));
        assertThrows(McpToolException.class, () -> ops.addText(doc, "root", "text", "x"));
        assertThrows(McpToolException.class, () -> ops.addText(doc, "nope", "text", "x"));
    }

    @Test
    void aSectionHoldsABoundedNumberOfBlocks() {
        String s = section("S", "bottom", null);
        for (int i = 0; i < PosterOps.MAX_CONTENT_PER_SECTION; i++) ops.addText(doc, s, "text", "p" + i);
        assertThrows(McpToolException.class, () -> ops.addText(doc, s, "text", "too many"));
    }

    // ---- removal ----------------------------------------------------------------------------------------------------------

    @Test
    void removingASectionTakesItsContentAndClosesTheGap() {
        String a = section("A", "bottom", null);
        String b = section("B", "bottom", null);
        String c = section("C", "bottom", null);
        String t = (String) ops.addText(doc, b, "text", "gone with B").get("blockId");

        Map<String, Object> r = ops.removeNode(doc, b);
        assertEquals(3, r.get("removedNodes"), "section + header + one text block");
        assertTrue(nodes().path(b).isMissingNode());
        assertTrue(nodes().path(b + "-header").isMissingNode());
        assertTrue(nodes().path(t).isMissingNode());
        assertTrue(doc.at("/layoutState").path(b).isMissingNode());
        assertFalse(nodes().at("/root/children").toString().contains(b));
        // the editor's heal keeps the grid at 3 rows and lets a neighbour grow into the gap: the two remaining
        // sections must still tile all 3 rows exactly -- no gap, no overlap
        assertEquals(3, doc.get("numRows").asInt());
        double aEnd = cell(a).get("row").asDouble() + cell(a).get("rowSpan").asDouble();
        double cEnd = cell(c).get("row").asDouble() + cell(c).get("rowSpan").asDouble();
        double first = Math.min(cell(a).get("row").asDouble(), cell(c).get("row").asDouble());
        double total = cell(a).get("rowSpan").asDouble() + cell(c).get("rowSpan").asDouble();
        assertEquals(0.0, first, 1e-9);
        assertEquals(3.0, total, 1e-9, "spans add up to the whole grid");
        assertEquals(3.0, Math.max(aEnd, cEnd), 1e-9);
        assertTrue(aEnd <= cell(c).get("row").asDouble() + 1e-9, "A ends where C begins");
    }

    @Test
    void removingTheOnlySectionLeavesAnEmptyLayout() {
        String a = section("A", "bottom", null);
        ops.removeNode(doc, a);
        assertTrue(doc.get("layoutState").isEmpty());
        assertEquals(1, nodes().size(), "only the root remains");
    }

    @Test
    void removingATextBlockHealsTheSectionsContentLayout() {
        String s = section("S", "bottom", null);
        String t1 = (String) ops.addText(doc, s, "text", "one").get("blockId");
        String t2 = (String) ops.addText(doc, s, "text", "two").get("blockId");
        ops.removeNode(doc, t1);
        JsonNode sec = nodes().get(s);
        assertTrue(nodes().path(t1).isMissingNode());
        assertFalse(sec.get("children").toString().contains(t1));
        JsonNode cl = sec.at("/properties/contentLayoutState");
        assertTrue(cl.path(t1).isMissingNode());
        assertEquals(sec.at("/properties/contentNumRows").asDouble(), cl.at("/" + t2 + "/rowSpan").asDouble(), 1e-9,
                "the remaining block grew to fill the whole content grid");
        assertEquals(0.0, cl.at("/" + t2 + "/row").asDouble(), 1e-9);
    }

    @Test
    void theRootAndUnknownNodesCannotBeRemoved() {
        String s = section("S", "bottom", null);
        assertThrows(McpToolException.class, () -> ops.removeNode(doc, "root"));
        assertThrows(McpToolException.class, () -> ops.removeNode(doc, "nope"));
        assertEquals(3, nodes().size());
    }

    @Test
    void theEditedPosterRoundTripsThroughJson() throws Exception {
        String s = section("Résumé — 日本", "bottom", null);
        ops.addText(doc, s, "text", "é ü 日本\nsecond line");
        assertEquals(doc, JSON.readTree(JSON.writeValueAsBytes(doc)));
    }

    // ---- styling ------------------------------------------------------------------------------------------------

    private com.scisketch.render.mcp.ToolArgs args(java.util.List<com.scisketch.render.mcp.ToolArg> declared, String json) throws Exception {
        return com.scisketch.render.mcp.ToolArgs.parse(declared, JSON.readTree(json));
    }

    private JsonNode props(String id) { return nodes().at("/" + id + "/properties"); }

    @Test
    void aThemeRecolorsSectionsHeadersAndTheBannerAndTheirText() throws Exception {
        String sec = section("Methods", "bottom", null);
        String title = (String) ops.addSection(doc, "title", null, "top", null).get("sectionId");
        String body = (String) ops.addText(doc, sec, "text", "Hello").get("blockId");
        String banner = (String) ops.addText(doc, title, "text", "Big title").get("blockId");

        Map<String, Object> out = ops.stylePoster(doc, args(PosterOps.POSTER_STYLE_ARGS, "{\"theme\":\"Navy Blue\"}"));
        assertEquals(java.util.List.of("theme"), out.get("applied"));
        assertEquals("#1A4CC8", props(sec).get("headerColor").asText());
        assertEquals("#FFFFFF", props(sec).get("fillColor").asText());
        assertEquals("#0D1F4E", props(title).get("fillColor").asText());
        assertEquals("#FFFFFF", props(banner).get("textColor").asText());
        assertEquals("#FFFFFF", props(sec + "-header").get("textColor").asText(), "the header block's own colour follows the theme");
        assertEquals("Navy Blue", doc.at("/settings/themeName").asText());
        assertEquals("#000000", props(body).get("textColor").asText(), "body text is left alone");
    }

    @Test
    void posterWideFieldsOverrideTheThemeAndUseInches() throws Exception {
        String sec = section("Results", "bottom", null);
        String body = (String) ops.addText(doc, sec, "text", "Findings").get("blockId");
        String banner = (String) ops.addText(doc, (String) ops.addSection(doc, "title", null, "top", null).get("sectionId"), "text", "Title").get("blockId");
        ops.stylePoster(doc, args(PosterOps.POSTER_STYLE_ARGS,
                "{\"theme\":\"Bright Teal\",\"backgroundColor\":\"#F4EFE6\",\"sectionBackground\":\"#FFF8EC\",\"headerColor\":\"#E07A5F\","
                        + "\"headerTextColor\":\"#222222\",\"sectionGap\":0.5,\"contentMargin\":0.4,\"headerHeight\":1.2,"
                        + "\"textBackground\":\"#FFFFFF\",\"textPadding\":0.25}"));
        assertEquals("#F4EFE6", doc.get("colour").asText());
        assertEquals("#FFF8EC", props(sec).get("fillColor").asText());
        assertEquals("#E07A5F", props(sec).get("headerColor").asText());
        assertEquals("#222222", props(sec + "-header").get("textColor").asText());
        assertEquals(48.0, doc.at("/settings/gap").asDouble(), 1e-9);
        assertEquals(38.4, props(sec).get("contentMargin").asDouble(), 1e-9);
        assertEquals(115.2, props(sec).get("headerHeight").asDouble(), 1e-9);
        assertEquals("#FFFFFF", props(body).get("backgroundFill").asText());
        for (String side : new String[] {"paddingTop", "paddingRight", "paddingBottom", "paddingLeft"}) assertEquals(24.0, props(body).get(side).asDouble(), 1e-9);

        assertFalse(props(banner).has("backgroundFill") && props(banner).get("backgroundFill").asText().equals("#FFFFFF"), "banner text keeps the banner's colour");
        assertFalse(props(banner).has("paddingTop") && props(banner).get("paddingTop").asDouble() == 24.0);
        ops.stylePoster(doc, args(PosterOps.POSTER_STYLE_ARGS, "{\"textBackground\":\"#00000000\"}"));
        assertEquals("transparent", props(body).get("backgroundFill").asText(), "alpha 0 means no background");
        assertThrows(com.scisketch.render.mcp.McpToolException.class, () -> ops.stylePoster(doc, args(PosterOps.POSTER_STYLE_ARGS, "{}")));
    }

    @Test
    void styleNodeAppliesWhatFitsTheKindAndExplainsWhatDoesNot() throws Exception {
        String sec = section("Intro", "bottom", null);
        String body = (String) ops.addText(doc, sec, "text", "x").get("blockId");
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + sec + "\",\"background\":\"#EAF4EA\",\"headerColor\":\"#2A6F4F\",\"contentMargin\":0.3}"));
        assertEquals("#EAF4EA", props(sec).get("fillColor").asText());
        assertEquals("#2A6F4F", props(sec).get("headerColor").asText());
        assertEquals(28.8, props(sec).get("contentMargin").asDouble(), 1e-9);
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + body + "\",\"background\":\"#FFFFFF\",\"padding\":0.2}"));
        assertEquals("#FFFFFF", props(body).get("backgroundFill").asText());
        assertEquals(19.2, props(body).get("paddingLeft").asDouble(), 1e-9);
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + sec + "-header\",\"background\":\"#123456\"}"));
        assertEquals("#123456", props(sec).get("headerColor").asText(), "a header's background is its section's header bar");

        var e1 = assertThrows(com.scisketch.render.mcp.McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + body + "\",\"headerColor\":\"#000000\"}")));
        assertTrue(e1.getMessage().contains("does not apply"));
        assertThrows(com.scisketch.render.mcp.McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + sec + "\",\"padding\":0.2}")));
        assertThrows(com.scisketch.render.mcp.McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + sec + "\"}")));
        assertThrows(com.scisketch.render.mcp.McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"nope\",\"background\":\"#000000\"}")));
    }

    @Test
    void paddingCanBeSetPerSideAndHorizontallyOrVerticallyForAllTextBlocks() throws Exception {
        String sec = section("Intro", "bottom", null);
        String a = (String) ops.addText(doc, sec, "text", "A").get("blockId");
        String b = (String) ops.addText(doc, sec, "text", "B").get("blockId");
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + a + "\",\"padding\":0.2,\"paddingRight\":0.5,\"paddingTop\":0}"));
        assertEquals(0.0, props(a).get("paddingTop").asDouble(), 1e-9);
        assertEquals(48.0, props(a).get("paddingRight").asDouble(), 1e-9, "a single side overrides the all-sides value");
        assertEquals(19.2, props(a).get("paddingLeft").asDouble(), 1e-9);
        assertEquals(19.2, props(a).get("paddingBottom").asDouble(), 1e-9);

        ops.stylePoster(doc, args(PosterOps.POSTER_STYLE_ARGS, "{\"textPadding\":0.1,\"textPaddingX\":0.4,\"textPaddingY\":0.2}"));
        for (String id : new String[] {a, b}) {
            assertEquals(38.4, props(id).get("paddingLeft").asDouble(), 1e-9);
            assertEquals(38.4, props(id).get("paddingRight").asDouble(), 1e-9);
            assertEquals(19.2, props(id).get("paddingTop").asDouble(), 1e-9);
            assertEquals(19.2, props(id).get("paddingBottom").asDouble(), 1e-9);
        }
        assertThrows(com.scisketch.render.mcp.McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + sec + "\",\"paddingLeft\":0.2}")));
    }

    // ---- delete on every component: headers, pictures with captions -------------------------------------------------------

    @Test
    void removingAHeaderZeroesTheBarAndAddHeaderBringsItBack() {
        String s = section("Methods", "bottom", null);
        Map<String, Object> r = ops.removeNode(doc, s + "-header");
        assertEquals("header", r.get("kind"));
        assertEquals(1, r.get("removedNodes"));
        assertTrue(nodes().path(s + "-header").isMissingNode());
        assertFalse(nodes().get(s).get("children").toString().contains(s + "-header"));
        assertEquals(0, props(s).get("headerHeight").asInt(), "the editor sets headerHeight to 0 so the colour bar disappears");

        assertThrows(McpToolException.class, () -> ops.addHeader(doc, "root", "x"));
        Map<String, Object> back = ops.addHeader(doc, s, "Methods again");
        assertEquals(s + "-header", back.get("headerId"));
        assertEquals("Methods again", props(s + "-header").get("text").asText());
        assertEquals(s + "-header", nodes().get(s).at("/children/0").asText(), "the header goes first");
        assertEquals(72.0, props(s).get("headerHeight").asDouble(), 1e-9, "the poster's default header height is restored");
        assertThrows(McpToolException.class, () -> ops.addHeader(doc, s, "twice"));
    }

    @Test
    void aTitleBannerHasNoHeaderToAdd() {
        String title = (String) ops.addSection(doc, "title", null, "top", null).get("sectionId");
        assertThrows(McpToolException.class, () -> ops.addHeader(doc, title, "x"));
    }

    @Test
    void anAttachedCaptionSplitsThePicturesOwnCellAndLeavesWithIt() {
        String s = section("Results", "bottom", null);
        String img = (String) ops.addImage(doc, s, "f1", "/api/s3/download/f1", 800, 600, "contain").get("blockId");
        Map<String, Object> r = ops.attachCaption(doc, img, "Fig. 1 Peak temperature");
        String cap = (String) r.get("captionId");

        JsonNode cl = nodes().at("/" + s + "/properties/contentLayoutState");
        assertEquals(0.5, cl.at("/" + img + "/rowSpan").asDouble(), 1e-9);
        assertEquals(0.5, cl.at("/" + cap + "/rowSpan").asDouble(), 1e-9);
        assertEquals(0.5, cl.at("/" + cap + "/row").asDouble(), 1e-9, "the caption sits under the picture");
        assertEquals(img, props(cap).get("imageId").asText());
        assertEquals("Fig. 1 Peak temperature", props(cap).get("text").asText());
        java.util.List<String> kids = new java.util.ArrayList<>();
        nodes().get(s).get("children").forEach(k -> kids.add(k.asText()));
        assertEquals(java.util.List.of(s + "-header", img, cap), kids);
        assertThrows(McpToolException.class, () -> ops.attachCaption(doc, img, "again"), "one caption per picture");
        assertThrows(McpToolException.class, () -> ops.attachCaption(doc, s, "not a picture"));

        Map<String, Object> removed = ops.removeNode(doc, img);
        assertEquals(2, removed.get("removedNodes"), "the picture and its attached caption");
        assertTrue(nodes().path(cap).isMissingNode());
        assertEquals(1, nodes().get(s).get("children").size(), "only the header is left");
    }

    @Test
    void aPlainCaptionIsNotRemovedWithAnotherPicture() {
        String s = section("Results", "bottom", null);
        String img = (String) ops.addImage(doc, s, "f1", "/api/s3/download/f1", 800, 600, "contain").get("blockId");
        String cap = (String) ops.addText(doc, s, "caption", "an ordinary caption").get("blockId");
        ops.removeNode(doc, img);
        assertTrue(nodes().path(cap).isObject(), "only captions attached to the picture go with it");
    }

    @Test
    void replacingAPictureKeepsItsFitZoomAndOffset() throws Exception {
        String s = section("Results", "bottom", null);
        String img = (String) ops.addImage(doc, s, "f1", "/api/s3/download/f1", 800, 600, "cover").get("blockId");
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + img + "\",\"imageScale\":2,\"imageOffsetX\":-120,\"imageOffsetY\":40}"));
        ops.replaceImage(doc, img, "f2", "/api/s3/download/f2", 100, 50);
        assertEquals("/api/s3/download/f2", props(img).get("url").asText());
        assertEquals("f2", props(img).get("fileId").asText());
        assertEquals(100, props(img).get("imagePxW").asInt());
        assertEquals("cover", props(img).get("objectFit").asText());
        assertEquals(2.0, props(img).get("imageScale").asDouble(), 1e-9);
        assertEquals(-120.0, props(img).get("imageOffsetX").asDouble(), 1e-9);
        assertThrows(McpToolException.class, () -> ops.replaceImage(doc, s, "f3", "u", 1, 1));
    }

    // ---- every setting of every component -----------------------------------------------------------------------------

    @Test
    void imagePositionAndZoomAreSettable() throws Exception {
        String s = section("Results", "bottom", null);
        String img = (String) ops.addImage(doc, s, "f1", "/api/s3/download/f1", 800, 600, "contain").get("blockId");
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + img + "\",\"imageScale\":1.5,\"imageOffsetX\":30,\"imageOffsetY\":-60,\"fit\":\"cover\"}"));
        assertEquals(1.5, props(img).get("imageScale").asDouble(), 1e-9);
        assertEquals(30.0, props(img).get("imageOffsetX").asDouble(), 1e-9);
        assertEquals(-60.0, props(img).get("imageOffsetY").asDouble(), 1e-9);
        assertEquals("cover", props(img).get("objectFit").asText());
        assertThrows(McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + s + "\",\"imageScale\":2}")));
    }

    @Test
    void sectionAndTitleBordersUseTheEditorsPropertyNames() throws Exception {
        String s = section("Intro", "bottom", null);
        String title = (String) ops.addSection(doc, "title", null, "top", null).get("sectionId");
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + s + "\",\"borderColor\":\"#1A3A8F\",\"borderWidth\":4,"
                + "\"borderEdges\":[\"top\",\"bottom\"],\"borderInsets\":[{\"side\":\"top\",\"start\":10,\"end\":20},{\"side\":\"bottom\",\"start\":-5}],\"sectionGap\":0.25}"));
        assertEquals("#1A3A8F", props(s).get("borderColor").asText());
        assertEquals(4.0, props(s).get("borderWidth").asDouble(), 1e-9);
        assertEquals("[\"top\",\"bottom\"]", props(s).get("borderEdges").toString());
        assertEquals(10.0, props(s).get("borderTopInsetStart").asDouble(), 1e-9);
        assertEquals(20.0, props(s).get("borderTopInsetEnd").asDouble(), 1e-9);
        assertEquals(-5.0, props(s).get("borderBottomInsetStart").asDouble(), 1e-9);
        assertTrue(props(s).path("borderBottomInsetEnd").isMissingNode(), "a side's end stays as it was when only start is given");
        assertEquals(24.0, props(s).get("sectionGap").asDouble(), 1e-9, "inches in, px stored");

        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + title + "\",\"borderColor\":\"#00000000\",\"borderWidth\":2}"));
        assertEquals("transparent", props(title).get("borderColor").asText());
        var bad = assertThrows(McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + s + "\",\"borderEdges\":[\"middle\"]}")));
        assertTrue(bad.getMessage().contains("top, bottom, left, right"));
        String t = (String) ops.addText(doc, s, "text", "x").get("blockId");
        assertThrows(McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + t + "\",\"borderWidth\":2}")));
    }

    @Test
    void aHeadersBorderIsStoredOnItsSection() throws Exception {
        String s = section("Intro", "bottom", null);
        ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + s + "-header\",\"headerBorderColor\":\"#FFFFFF\",\"headerBorderWidth\":3,"
                + "\"headerBorderEdges\":[\"bottom\"],\"headerBorderInsets\":[{\"side\":\"bottom\",\"start\":5,\"end\":5}]}"));
        assertEquals("#FFFFFF", props(s).get("headerBorderColor").asText());
        assertEquals(3.0, props(s).get("headerBorderWidth").asDouble(), 1e-9);
        assertEquals("[\"bottom\"]", props(s).get("headerBorderEdges").toString());
        assertEquals(5.0, props(s).get("headerBorderBottomInsetStart").asDouble(), 1e-9);
        assertTrue(props(s + "-header").path("headerBorderColor").isMissingNode(), "nothing is written on the header node itself");
        assertThrows(McpToolException.class, () -> ops.styleNode(doc, args(PosterOps.NODE_STYLE_ITEM, "{\"nodeId\":\"" + s + "-header\",\"borderColor\":\"#FFFFFF\"}")));
    }

    @Test
    void styleOfShowsWhatTheSidePanelShows() {
        String s = section("Intro", "bottom", null);
        String t = (String) ops.addText(doc, s, "text", "x").get("blockId");
        Map<String, Object> text = PosterOps.styleOf(nodes().get(t));
        assertEquals(30L, text.get("fontSize"));
        assertEquals("justify", text.get("textAlign"));
        assertEquals(1.15, (double) text.get("lineHeight"), 1e-9);
        assertEquals("none", text.get("listStyle"));
        Map<String, Object> sec = PosterOps.styleOf(nodes().get(s));
        assertEquals("#FFFFFF", sec.get("fillColor"));
        assertTrue(sec.containsKey("headerColor"));
        assertTrue(PosterOps.styleOf(nodes().get("root")).isEmpty());
    }

    // ---- canvas size, presets, background ------------------------------------------------------------------------------

    private java.util.List<com.scisketch.render.mcp.ToolArg> canvasArgs() {
        return java.util.List.of(
                com.scisketch.render.mcp.ToolArg.enumOf("preset", "", null, PosterOps.CANVAS_PRESET_IDS.toArray(new String[0])),
                com.scisketch.render.mcp.ToolArg.number("width", "", 0.01, 100000, false),
                com.scisketch.render.mcp.ToolArg.number("height", "", 0.01, 100000, false),
                com.scisketch.render.mcp.ToolArg.enumOf("unit", "", null, PosterOps.CANVAS_UNITS.toArray(new String[0])),
                com.scisketch.render.mcp.ToolArg.enumOf("aspect", "", null, PosterOps.ASPECT_IDS.toArray(new String[0])),
                com.scisketch.render.mcp.ToolArg.color("backgroundColor", ""));
    }

    @Test
    void presetsMatchTheEditorsMenuAndConvertUnits() throws Exception {
        assertEquals(13, PosterOps.CANVAS_PRESETS.size());
        assertEquals(java.util.List.of("24x36in", "36x48in", "A0-portrait", "A1-portrait", "48x36in", "56x36in", "60x36in", "A0-landscape",
                "20x30in", "30x40in", "42x60in", "B0-portrait", "B1-portrait"), PosterOps.CANVAS_PRESET_IDS);

        Map<String, Object> a0 = ops.setCanvas(doc, args(canvasArgs(), "{\"preset\":\"A0-landscape\"}"));
        assertEquals(4493.86, (double) a0.get("widthPx"), 0.01, "1189 mm at 96 dpi");
        assertEquals(3178.58, (double) a0.get("heightPx"), 0.01, "841 mm at 96 dpi");
        assertEquals("A0-landscape", a0.get("preset"));
        assertEquals(4493.86, doc.get("width").asDouble(), 0.01);
        assertTrue(a0.get("note").toString().contains("do not scale"));

        Map<String, Object> back = ops.setCanvas(doc, args(canvasArgs(), "{\"preset\":\"48x36in\"}"));
        assertEquals(4608.0, (double) back.get("widthPx"), 1e-9);
        assertEquals(1.0, (double) back.get("typeScaleVs48in"), 1e-9);
        assertEquals("48x36in", back.get("preset"));
    }

    @Test
    void customSizesUseUnitsAspectAndTheColour() throws Exception {
        Map<String, Object> r = ops.setCanvas(doc, args(canvasArgs(), "{\"width\":100,\"height\":70,\"unit\":\"cm\"}"));
        assertEquals(3779.53, (double) r.get("widthPx"), 0.01);
        assertEquals(2645.67, (double) r.get("heightPx"), 0.01);
        assertFalse(r.containsKey("preset"));

        ops.setCanvas(doc, args(canvasArgs(), "{\"width\":40,\"aspect\":\"16:9\"}"));
        assertEquals(3840.0, doc.get("width").asDouble(), 1e-9);
        assertEquals(2160.0, doc.get("height").asDouble(), 1e-9, "the height follows the width for an aspect");
        ops.setCanvas(doc, args(canvasArgs(), "{\"height\":24,\"aspect\":\"2:3\"}"));
        assertEquals(1536.0, doc.get("width").asDouble(), 1e-9, "with only a height the width follows");

        ops.setCanvas(doc, args(canvasArgs(), "{\"width\":600,\"unit\":\"px\"}"));
        assertEquals(600.0, doc.get("width").asDouble(), 1e-9);
        assertEquals(2304.0, doc.get("height").asDouble(), 1e-9, "a side not given is left alone");

        ops.setCanvas(doc, args(canvasArgs(), "{\"backgroundColor\":\"#F4EFE6\"}"));
        assertEquals("#F4EFE6", doc.get("colour").asText());
        assertEquals(600.0, doc.get("width").asDouble(), 1e-9, "colour alone leaves the size");
    }

    @Test
    void canvasSizeIsBoundedAndNeedsSomethingToDo() {
        assertThrows(McpToolException.class, () -> ops.setCanvas(doc, args(canvasArgs(), "{}")));
        assertThrows(McpToolException.class, () -> ops.setCanvas(doc, args(canvasArgs(), "{\"width\":0.5,\"unit\":\"in\"}")), "under the editor's 90 px floor");
        assertThrows(McpToolException.class, () -> ops.setCanvas(doc, args(canvasArgs(), "{\"width\":300,\"unit\":\"in\"}")), "over the 20000 px ceiling");
        assertEquals(4608.0, doc.get("width").asDouble(), 1e-9, "a refused change leaves the poster alone");
    }

    @Test
    void theBackgroundImageIsSetAndCleared() {
        ops.setBackgroundImage(doc, "/api/s3/download/bg1");
        assertEquals("/api/s3/download/bg1", doc.get("backgroundImage").asText());
        assertTrue((Boolean) ops.settingsOf(doc).get("hasBackgroundImage"));
        ops.setBackgroundImage(doc, null);
        assertFalse(doc.has("backgroundImage"));
        assertFalse((Boolean) ops.settingsOf(doc).get("hasBackgroundImage"));
    }

    @Test
    void settingsSummaryDescribesTheCanvasAndSpacing() {
        section("A", "bottom", null);
        Map<String, Object> s = ops.settingsOf(doc);
        assertEquals(48.0, (double) s.get("widthIn"), 1e-9);
        assertEquals(36.0, (double) s.get("heightIn"), 1e-9);
        assertEquals("48x36in", s.get("preset"));
        assertEquals(1, s.get("sections"));
        assertEquals(false, s.get("hasTitleBanner"));
        @SuppressWarnings("unchecked") Map<String, Object> st = (Map<String, Object>) s.get("settings");
        assertEquals(0.75, (double) st.get("sectionGapIn"), 1e-9);
        assertEquals(0.25, (double) st.get("contentMarginIn"), 1e-9);
    }

    // ---- resizing (dragging dividers) ---------------------------------------------------------------------------------

    private String[] threeColumns() {
        String a = section("Background", "bottom", null);
        String b = section("Methods", "right", null);
        String c = section("Results", "right", null);
        return new String[] {a, b, c};
    }

    private double pct(String id, String axis) {
        return (double) PosterOps.shareOf(doc, id).get(axis);
    }

    @Test
    void movingADividerGrowsOneSectionAndShrinksTheNeighbour() {
        String[] c = threeColumns();
        assertEquals(33.33, pct(c[1], "widthPct"), 0.01);
        Map<String, Object> r = ops.resizeSections(doc, c[1], "right", 50.0, null);
        assertEquals(50.0, pct(c[1], "widthPct"), 0.01, "Methods now takes half the width");
        assertEquals(16.67, pct(c[2], "widthPct"), 0.01, "Results gave up the difference");
        assertEquals(33.33, pct(c[0], "widthPct"), 0.01, "the far column is untouched");
        assertEquals(3.0, cell(c[1]).get("colSpan").asDouble() + cell(c[2]).get("colSpan").asDouble() + cell(c[0]).get("colSpan").asDouble(), 1e-9, "still tiles the grid");
        assertEquals(cell(c[1]).get("col").asDouble() + cell(c[1]).get("colSpan").asDouble(), cell(c[2]).get("col").asDouble(), 1e-9, "no gap between them");
        assertEquals(2, ((java.util.List<?>) r.get("sections")).size());
        assertFalse(r.containsKey("limited"));
    }

    @Test
    void deltaGrowsOrShrinksAndTheLeftEdgeTradesWithTheLeftNeighbour() {
        String[] c = threeColumns();
        ops.resizeSections(doc, c[1], "left", null, 10.0);   // Methods grows by 10% of the width by pulling its left edge into Background
        assertEquals(43.33, pct(c[1], "widthPct"), 0.01);
        assertEquals(23.33, pct(c[0], "widthPct"), 0.01);
        ops.resizeSections(doc, c[1], "left", null, -10.0);
        assertEquals(33.33, pct(c[1], "widthPct"), 0.01);
        assertEquals(33.33, pct(c[0], "widthPct"), 0.01);
    }

    @Test
    void aDividerStopsAtTheMinimumPanelSizeAndSaysSo() {
        String[] c = threeColumns();
        Map<String, Object> r = ops.resizeSections(doc, c[1], "right", 95.0, null);
        assertTrue(r.containsKey("limited"));
        assertTrue(cell(c[2]).get("colSpan").asDouble() >= 0.1 - 1e-9, "the neighbour keeps at least the minimum width");
        var e = assertThrows(McpToolException.class, () -> ops.resizeSections(doc, c[1], "right", 99.0, null));
        assertTrue(e.getMessage().contains("minimum") || e.getMessage().contains("already"));
    }

    @Test
    void anOuterEdgeHasNothingToTradeWith() {
        String[] c = threeColumns();
        var e = assertThrows(McpToolException.class, () -> ops.resizeSections(doc, c[0], "left", 40.0, null));
        assertTrue(e.getMessage().contains("outer border"));
        assertThrows(McpToolException.class, () -> ops.resizeSections(doc, c[0], "top", 40.0, null));
        assertThrows(McpToolException.class, () -> ops.resizeSections(doc, "nope", "right", 40.0, null));
        assertThrows(McpToolException.class, () -> ops.resizeSections(doc, c[0] + "-header", "right", 40.0, null), "only top-level sections have layout cells");
    }

    @Test
    void theTitleBannerAndTheSectionsBelowTradeHeight() {
        String[] c = threeColumns();
        String title = (String) ops.addSection(doc, "title", null, "top", null).get("sectionId");
        assertEquals(15.0, pct(title, "heightPct"), 0.01);
        ops.resizeSections(doc, title, "bottom", 25.0, null);
        assertEquals(25.0, pct(title, "heightPct"), 0.01);
        for (String id : c) assertEquals(75.0, pct(id, "heightPct"), 0.01, "all three columns shrank together");
        assertEquals(cell(title).get("rowSpan").asDouble(), cell(c[0]).get("row").asDouble(), 1e-9, "the columns still start under the banner");
    }

    @Test
    void aSplitColumnMovesItsDividerAlone() {
        String[] c = threeColumns();
        String lower = section("Conclusions", "bottom", c[2]);   // splits Results in two
        assertEquals(50.0, pct(c[2], "heightPct"), 0.01);
        ops.resizeSections(doc, lower, "top", 25.0, null);
        assertEquals(25.0, pct(lower, "heightPct"), 0.01);
        assertEquals(75.0, pct(c[2], "heightPct"), 0.01);
        assertEquals(100.0, pct(c[1], "heightPct"), 0.01, "the other columns are untouched");
    }

    @Test
    void resizingToTheSizeItAlreadyHasIsRefused() {
        String[] c = threeColumns();
        assertThrows(McpToolException.class, () -> ops.resizeSections(doc, c[1], "right", 100.0 / 3, null));
    }

    @Test
    void blockHeightsAreSharedByWeight() throws Exception {
        String s = section("Results", "bottom", null);
        String t = (String) ops.addText(doc, s, "text", "finding").get("blockId");
        String img = (String) ops.addImage(doc, s, "f1", "/api/s3/download/f1", 800, 600, "contain").get("blockId");
        String cap = (String) ops.addText(doc, s, "caption", "caption").get("blockId");
        JsonNode cl = nodes().at("/" + s + "/properties/contentLayoutState");
        assertEquals(1.0, cl.at("/" + img + "/rowSpan").asDouble(), 1e-9, "equal thirds to start with");

        Map<String, Object> r = ops.resizeBlocks(doc, s, weights(t, "1", img, "8", cap, "1"));
        cl = nodes().at("/" + s + "/properties/contentLayoutState");
        assertEquals(0.3, cl.at("/" + t + "/rowSpan").asDouble(), 1e-9);
        assertEquals(2.4, cl.at("/" + img + "/rowSpan").asDouble(), 1e-9);
        assertEquals(0.3, cl.at("/" + cap + "/rowSpan").asDouble(), 1e-9);
        assertEquals(0.0, cl.at("/" + t + "/row").asDouble(), 1e-9);
        assertEquals(0.3, cl.at("/" + img + "/row").asDouble(), 1e-9);
        assertEquals(2.7, cl.at("/" + cap + "/row").asDouble(), 1e-9, "blocks stay stacked in order with no gaps");
        assertEquals(3, ((java.util.List<?>) r.get("blocks")).size());

        assertThrows(McpToolException.class, () -> ops.resizeBlocks(doc, s, weights(t, "1", img, "1")), "a weight for every block");
        assertThrows(McpToolException.class, () -> ops.resizeBlocks(doc, s, weights(t, "1", img, "1", "nope", "1")));
        assertThrows(McpToolException.class, () -> ops.resizeBlocks(doc, s, weights(t, "0.1", img, "50", cap, "50")), "no block under 4%");
        ops.resizeBlocks(doc, s, weights(t, "1", img, "1", cap, "1"));
        assertEquals(1.0, nodes().at("/" + s + "/properties/contentLayoutState/" + img + "/rowSpan").asDouble(), 1e-9, "equal weights restore equal thirds");
    }

    private java.util.List<com.scisketch.render.mcp.ToolArgs> weights(String... pairs) {
        java.util.List<com.scisketch.render.mcp.ToolArg> item = java.util.List.of(
                com.scisketch.render.mcp.ToolArg.id("nodeId", "", true), com.scisketch.render.mcp.ToolArg.number("weight", "", 0.1, 100, true));
        java.util.List<com.scisketch.render.mcp.ToolArgs> list = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < pairs.length; i += 2) list.add(args(item, "{\"nodeId\":\"" + pairs[i] + "\",\"weight\":" + pairs[i + 1] + "}"));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return list;
    }
}
