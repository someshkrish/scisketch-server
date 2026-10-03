package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.McpToolException;
import com.scisketch.render.mcp.ToolArgs;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SceneOpsTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ObjectNode doc;
    private ObjectNode graph;

    @BeforeEach
    void setUp() {
        doc = JSON.createObjectNode();
        SceneOps.bootstrapIllustration(doc);
        graph = SceneOps.graphFor(doc, false, null);
    }

    private static ToolArgs shape(String json) throws Exception {
        return ToolArgs.parse(SceneOps.SHAPE_ITEM, JSON.readTree(json));
    }

    private static ToolArgs update(String json) throws Exception {
        return ToolArgs.parse(SceneOps.UPDATE_ITEM, JSON.readTree(json));
    }

    private JsonNode node(String id) {
        return graph.get("nodes").get(id);
    }

    private String add(String json) throws Exception {
        return SceneOps.addShape(graph, shape(json));
    }

    // ---- bootstrap & slides ------------------------------------------------------------------------

    @Test
    void anEmptyIllustrationGetsOneSlideLikeTheEditorWouldCreate() {
        assertEquals("2.0", doc.get("version").asText());
        assertEquals(1, doc.get("layers").size());
        JsonNode slide = doc.get("layers").get(0);
        assertEquals("Slide 1", slide.get("title").asText());
        assertEquals(960, slide.get("width").asInt());
        String rootId = slide.at("/sceneGraph/root").asText();
        assertEquals(slide.get("id").asText() + "-root", rootId);
        assertEquals("root", slide.at("/sceneGraph/nodes/" + rootId + "/type").asText());
    }

    @Test
    void bootstrapDoesNotTouchAnIllustrationThatAlreadyHasSlides() {
        String before = doc.toString();
        SceneOps.bootstrapIllustration(doc);
        assertEquals(before, doc.toString());
    }

    @Test
    void addAndRenameSlides() {
        String id = SceneOps.addSlide(doc, "Results");
        assertEquals(2, doc.get("layers").size());
        assertEquals(1, doc.get("layers").get(1).get("order").asInt());
        SceneOps.renameSlide(doc, id, "Results v2");
        assertEquals("Results v2", doc.get("layers").get(1).get("title").asText());
        assertThrows(McpToolException.class, () -> SceneOps.renameSlide(doc, "nope", "x"));
        assertThrows(McpToolException.class, () -> SceneOps.graphFor(doc, false, "nope"));
    }

    @Test
    void slideCountIsCapped() {
        for (int i = 1; i < SceneOps.MAX_SLIDES; i++) SceneOps.addSlide(doc, "s" + i);
        assertThrows(McpToolException.class, () -> SceneOps.addSlide(doc, "one too many"));
    }

    // ---- adding shapes: node format must match what the editor writes --------------------------------

    @Test
    void aRectangleIsATopLeftAnchoredNodeInTheEditorFormat() throws Exception {
        String id = add("{\"kind\":\"rect\",\"x\":10,\"y\":20,\"width\":120,\"height\":80,\"fill\":\"#FF0000\"}");
        JsonNode n = node(id);
        assertEquals("rect", n.get("type").asText());
        assertEquals(graph.get("root").asText(), n.get("parent").asText());
        assertEquals(10, n.at("/transform/x").asDouble());
        assertEquals(20, n.at("/transform/y").asDouble());
        assertEquals(1, n.at("/transform/scaleX").asInt());
        assertEquals(120, n.at("/properties/width").asDouble());
        assertEquals("#FF0000", n.at("/properties/fill").asText());
        assertEquals("#475569", n.at("/properties/stroke").asText(), "palette default stroke");
        assertEquals(1, n.at("/properties/opacity").asInt());
        assertTrue(n.at("/properties/visible").asBoolean());
        assertFalse(n.at("/properties/locked").asBoolean());
        assertTrue(n.at("/properties").path("type").isMissingNode(), "type is a node field, not a property");
        assertTrue(n.has("metadata"));
        // registered under the root
        assertEquals(id, graph.at("/nodes/" + graph.get("root").asText() + "/children/0").asText());
    }

    @Test
    void centreAnchoredShapesAreConvertedFromTopLeftCoordinates() throws Exception {
        JsonNode circle = node(add("{\"kind\":\"circle\",\"x\":100,\"y\":100,\"width\":50,\"height\":50}"));
        assertEquals("circle", circle.get("type").asText());
        assertEquals(125, circle.at("/transform/x").asDouble());
        assertEquals(125, circle.at("/transform/y").asDouble());
        assertEquals(25, circle.at("/properties/radius").asDouble());

        JsonNode tri = node(add("{\"kind\":\"triangle\",\"x\":0,\"y\":0,\"width\":100,\"height\":100}"));
        assertEquals("regularPolygon", tri.get("type").asText());
        assertEquals(3, tri.at("/properties/sides").asInt());
        assertEquals(50, tri.at("/transform/x").asDouble());

        assertEquals(6, node(add("{\"kind\":\"hexagon\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}")).at("/properties/sides").asInt());
        assertEquals(5, node(add("{\"kind\":\"pentagon\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}")).at("/properties/sides").asInt());
        JsonNode star = node(add("{\"kind\":\"star\",\"x\":0,\"y\":0,\"width\":100,\"height\":100}"));
        assertEquals(50, star.at("/properties/outerRadius").asDouble());
        assertEquals(25, star.at("/properties/innerRadius").asDouble());
        assertEquals("diamond", node(add("{\"kind\":\"diamond\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}")).get("type").asText());
    }

    @Test
    void roundedRectIsARectWithACornerRadius() throws Exception {
        JsonNode n = node(add("{\"kind\":\"rounded_rect\",\"x\":0,\"y\":0,\"width\":100,\"height\":40}"));
        assertEquals("rect", n.get("type").asText());
        assertEquals(10, n.at("/properties/cornerRadius").asDouble());
    }

    @Test
    void textNodesCarryTheFullEditorDefaults() throws Exception {
        JsonNode n = node(add("{\"kind\":\"text\",\"x\":5,\"y\":6,\"text\":\"Hello\\nWorld\",\"fontSize\":24,\"fill\":\"#112233\"}"));
        assertEquals("text", n.get("type").asText());
        assertEquals("Hello\nWorld", n.at("/properties/text").asText());
        assertEquals(24, n.at("/properties/fontSize").asDouble());
        assertEquals("Arial", n.at("/properties/fontFamily").asText());
        assertEquals("#112233", n.at("/properties/fill").asText());
        assertEquals(200, n.at("/properties/width").asDouble());
        assertEquals("None", n.at("/properties/curve").asText());
        assertFalse(n.at("/properties/textShadow/enabled").asBoolean());
        assertEquals(5, n.at("/transform/x").asDouble(), "text is top-left anchored");
    }

    /** The editor draws a line's points at (transform + p - 2*mid), so the node must sit at the END point. */
    @Test
    void linesAndArrowsAreDrawnFromTheStartPointToTheEndPoint() throws Exception {
        String id = add("{\"kind\":\"arrow\",\"x\":10,\"y\":20,\"x2\":110,\"y2\":20}");
        JsonNode arrow = node(id);
        assertEquals("arrow", arrow.get("type").asText());
        assertEquals(110, arrow.at("/transform/x").asDouble(), "node sits at the end point");
        assertEquals(20, arrow.at("/transform/y").asDouble());
        assertEquals(100, arrow.at("/properties/points/2").asDouble());
        assertEquals("arrow", arrow.at("/properties/arrowEnd").asText());
        JsonNode listed = SceneOps.listNodes(graph, 0, 10).get(0);
        assertEquals(10, listed.get("x").asDouble(), "start is reported back as asked");
        assertEquals(20, listed.get("y").asDouble());
        assertEquals(110, listed.get("x2").asDouble());
        assertEquals(20, listed.get("y2").asDouble());

        // the same arithmetic the editor uses (svgLineShapes.renderPointsLineSVG), computed independently
        double mid = 100 / 2.0;
        assertEquals(10, arrow.at("/transform/x").asDouble() + 0 - 2 * mid);
        assertEquals(110, arrow.at("/transform/x").asDouble() + 100 - 2 * mid);
    }

    @Test
    void linesPointingLeftOrUpAreStillPlacedCorrectly() throws Exception {
        add("{\"kind\":\"line\",\"x\":0,\"y\":0,\"x2\":-50,\"y2\":30}");
        add("{\"kind\":\"line\",\"x\":200,\"y\":200,\"x2\":150,\"y2\":100}");
        var l = SceneOps.listNodes(graph, 0, 10);
        assertEquals(0, l.get(0).get("x").asDouble());
        assertEquals(0, l.get(0).get("y").asDouble());
        assertEquals(-50, l.get(0).get("x2").asDouble());
        assertEquals(30, l.get(0).get("y2").asDouble());
        assertEquals(200, l.get(1).get("x").asDouble());
        assertEquals(200, l.get(1).get("y").asDouble());
        assertEquals(150, l.get(1).get("x2").asDouble());
        assertEquals(100, l.get(1).get("y2").asDouble());
        assertEquals("none", node(l.get(0).get("id").asText()).at("/properties/arrowEnd").asText());
    }

    @Test
    void aLineCanBeMovedWholeOrReAimed() throws Exception {
        String id = add("{\"kind\":\"line\",\"x\":10,\"y\":20,\"x2\":110,\"y2\":70}");
        SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\",\"x\":300,\"y\":400}"));
        JsonNode moved = SceneOps.listNodes(graph, 0, 10).get(0);
        assertEquals(300, moved.get("x").asDouble());
        assertEquals(400, moved.get("y").asDouble());
        assertEquals(400, moved.get("x2").asDouble(), "length and direction are kept");
        assertEquals(450, moved.get("y2").asDouble());

        SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\",\"x2\":500,\"y2\":100}"));
        JsonNode aimed = SceneOps.listNodes(graph, 0, 10).get(0);
        assertEquals(300, aimed.get("x").asDouble(), "start unchanged");
        assertEquals(400, aimed.get("y").asDouble());
        assertEquals(500, aimed.get("x2").asDouble());
        assertEquals(100, aimed.get("y2").asDouble());
    }

    @Test
    void linesRejectFieldsThatDoNotApplyToThem() throws Exception {
        String id = add("{\"kind\":\"line\",\"x\":0,\"y\":0,\"x2\":10,\"y2\":10}");
        for (String f : new String[] {"\"rotation\":10", "\"width\":50", "\"text\":\"x\"", "\"cornerRadius\":3"}) {
            assertThrows(McpToolException.class, () -> SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\"," + f + "}")), f);
        }
        assertThrows(McpToolException.class, () -> add("{\"kind\":\"arrow\",\"x\":0,\"y\":0,\"x2\":10,\"y2\":10,\"rotation\":5}"));
        String rect = add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}");
        assertThrows(McpToolException.class, () -> SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + rect + "\",\"x2\":5}")));
        SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\",\"stroke\":\"#FF0000\",\"strokeWidth\":6}"));
        assertEquals("#FF0000", node(id).at("/properties/stroke").asText());
    }

    @Test
    void kindSpecificRequirementsAreEnforced() {
        assertThrows(McpToolException.class, () -> add("{\"kind\":\"rect\",\"x\":0,\"y\":0}"));
        assertThrows(McpToolException.class, () -> add("{\"kind\":\"text\",\"x\":0,\"y\":0}"));
        assertThrows(McpToolException.class, () -> add("{\"kind\":\"line\",\"x\":0,\"y\":0}"));
    }

    @Test
    void invalidInputIsRejectedBeforeAnythingIsBuilt() {
        String[] bad = {
                "{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":-5,\"height\":10}",
                "{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":999999}",
                "{\"kind\":\"rect\",\"x\":99999999,\"y\":0,\"width\":10,\"height\":10}",
                "{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10,\"fill\":\"red\"}",
                "{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10,\"fill\":\"url(javascript:alert(1))\"}",
                "{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10,\"opacity\":2}",
                "{\"kind\":\"spaceship\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}",
                "{\"kind\":\"text\",\"x\":0,\"y\":0,\"text\":\"" + "a".repeat(2001) + "\"}",
                "{\"kind\":\"text\",\"x\":0,\"y\":0,\"text\":\"bell\\u0007\"}",
                "{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10,\"onclick\":\"x\"}",
        };
        for (String json : bad) {
            assertThrows(McpToolException.class, () -> shape(json), json);
        }
        assertEquals(1, graph.get("nodes").size(), "nothing was added");
    }

    @Test
    void fontFamilyCannotCarryMarkup() {
        assertThrows(McpToolException.class, () -> add("{\"kind\":\"text\",\"x\":0,\"y\":0,\"text\":\"a\",\"fontFamily\":\"Arial;}<script>\"}"));
    }

    @Test
    void aSlideCannotGrowWithoutBound() throws Exception {
        for (int i = 0; i < SceneOps.MAX_NODES_PER_GRAPH - 1; i++) {
            add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":1,\"height\":1}");
        }
        assertEquals(SceneOps.MAX_NODES_PER_GRAPH, graph.get("nodes").size());
        assertThrows(McpToolException.class, () -> add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":1,\"height\":1}"));
    }

    // ---- updating ---------------------------------------------------------------------------------------

    @Test
    void moveAndRecolourARectangle() throws Exception {
        String id = add("{\"kind\":\"rect\",\"x\":10,\"y\":20,\"width\":120,\"height\":80}");
        SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\",\"x\":300,\"y\":40,\"fill\":\"#00FF00\",\"rotation\":15}"));
        JsonNode n = node(id);
        assertEquals(300, n.at("/transform/x").asDouble());
        assertEquals(40, n.at("/transform/y").asDouble());
        assertEquals(15, n.at("/transform/rotation").asDouble());
        assertEquals("#00FF00", n.at("/properties/fill").asText());
    }

    @Test
    void resizingACentredShapeKeepsItsTopLeftCorner() throws Exception {
        String id = add("{\"kind\":\"circle\",\"x\":100,\"y\":100,\"width\":50,\"height\":50}");
        SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\",\"width\":100,\"height\":100}"));
        JsonNode n = node(id);
        assertEquals(50, n.at("/properties/radius").asDouble());
        assertEquals(150, n.at("/transform/x").asDouble(), "centre moved so the top-left stays at 100");
        assertEquals(150, n.at("/transform/y").asDouble());
    }

    @Test
    void movingACentredShapeUsesTopLeftCoordinates() throws Exception {
        String id = add("{\"kind\":\"circle\",\"x\":0,\"y\":0,\"width\":40,\"height\":40}");
        SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\",\"x\":100,\"y\":200}"));
        assertEquals(120, node(id).at("/transform/x").asDouble());
        assertEquals(220, node(id).at("/transform/y").asDouble());
    }

    @Test
    void textCanOnlyBeSetOnTextNodes() throws Exception {
        String rect = add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}");
        String text = add("{\"kind\":\"text\",\"x\":0,\"y\":0,\"text\":\"a\"}");
        assertThrows(McpToolException.class, () -> SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + rect + "\",\"text\":\"x\"}")));
        SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + text + "\",\"text\":\"changed\"}"));
        assertEquals("changed", node(text).at("/properties/text").asText());
    }

    @Test
    void lockedNodesAndTheRootAreNeverEdited() throws Exception {
        String id = add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}");
        ((ObjectNode) node(id).get("properties")).put("locked", true);
        assertThrows(McpToolException.class, () -> SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\",\"x\":5}")));
        String rootId = graph.get("root").asText();
        assertThrows(McpToolException.class, () -> SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + rootId + "\",\"x\":5}")));
    }

    @Test
    void unknownNodesAndEmptyUpdatesAreRejected() throws Exception {
        String id = add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}");
        assertThrows(McpToolException.class, () -> SceneOps.updateNode(graph, false, update("{\"nodeId\":\"missing\",\"x\":5}")));
        assertThrows(McpToolException.class, () -> SceneOps.updateNode(graph, false, update("{\"nodeId\":\"" + id + "\"}")));
    }

    // ---- posters ------------------------------------------------------------------------------------------

    private ObjectNode posterDoc() throws Exception {
        return (ObjectNode) JSON.readTree("""
                {"version":"2.0","layoutState":{},"sceneGraph":{"root":"root","nodes":{
                  "root":{"id":"root","type":"root","parent":null,"children":["h1"]},
                  "h1":{"id":"h1","type":"text","subType":"header","parent":"root","children":[],
                        "transform":{"x":0,"y":0},"properties":{"text":"HEADER","fontSize":40,"fill":"#000000"}}}}}""");
    }

    @Test
    void onPostersOnlyTextStylingCanChange() throws Exception {
        ObjectNode poster = posterDoc();
        ObjectNode g = SceneOps.graphFor(poster, true, null);
        SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\",\"text\":\"Cell signalling\",\"fontSize\":48,\"fill\":\"#2F8F6A\"}"));
        assertEquals("Cell signalling", g.at("/nodes/h1/properties/text").asText());
        assertEquals(48, g.at("/nodes/h1/properties/fontSize").asDouble());
        for (String field : new String[] {"\"x\":5", "\"y\":5", "\"width\":50", "\"height\":50", "\"rotation\":10", "\"stroke\":\"#000000\""}) {
            assertThrows(McpToolException.class, () -> SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\"," + field + "}")), field);
        }
    }

    @Test
    void posterTextStylingUsesThePostersOwnPropertyNames() throws Exception {
        ObjectNode g = SceneOps.graphFor(posterDoc(), true, null);
        SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\",\"fill\":\"#2F8F6A\",\"align\":\"center\",\"fontStyle\":\"bold\",\"fontFamily\":\"Roboto\"}"));
        JsonNode p = g.at("/nodes/h1/properties");
        assertEquals("#2F8F6A", p.get("textColor").asText(), "colour is textColor on posters (fill is the block background)");
        assertEquals("center", p.get("textAlign").asText());
        assertEquals("bold", p.get("fontWeight").asText());
        assertEquals("#000000", p.get("fill").asText(), "the block background is untouched");
        assertTrue(p.path("align").isMissingNode(), "no illustration-style alignment name leaks in");
        assertEquals("normal", p.get("fontStyle").asText(), "italics live in fontStyle on posters, so bold alone is not italic");
        assertThrows(McpToolException.class, () -> SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\",\"opacity\":0.5}")));
    }

    @Test
    void posterTextTakesTheWholeTextPanel() throws Exception {
        ObjectNode g = SceneOps.graphFor(posterDoc(), true, null);
        SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\",\"fontStyle\":\"bold italic\",\"align\":\"justify\",\"verticalAlign\":\"middle\","
                + "\"lineHeight\":1.5,\"listStyle\":\"bullet\",\"textDecoration\":\"underline\",\"fontFamily\":\"inter\"}"));
        JsonNode p = g.at("/nodes/h1/properties");
        assertEquals("bold", p.get("fontWeight").asText());
        assertEquals("italic", p.get("fontStyle").asText());
        assertEquals("justify", p.get("textAlign").asText());
        assertEquals("middle", p.get("verticalAlign").asText());
        assertEquals(1.5, p.get("lineHeight").asDouble(), 1e-9);
        assertEquals("bullet", p.get("listStyle").asText());
        assertEquals("underline", p.get("textDecoration").asText());
        assertEquals("Inter", p.get("fontFamily").asText(), "matched to the editor's own font name");

        SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\",\"fontStyle\":\"italic\"}"));
        assertEquals("normal", g.at("/nodes/h1/properties/fontWeight").asText(), "italic alone turns bold off");
        SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\",\"fontStyle\":\"normal\",\"align\":\"left\",\"listStyle\":\"none\"}"));
        assertEquals("normal", g.at("/nodes/h1/properties/fontStyle").asText());
        assertEquals("left", g.at("/nodes/h1/properties/textAlign").asText());
        var e = assertThrows(McpToolException.class, () -> SceneOps.updateNode(g, true, update("{\"nodeId\":\"h1\",\"fontFamily\":\"Comic Sans MS\"}")));
        assertTrue(e.getMessage().contains("Roboto, Inter, Outfit, Helvetica"));
    }

    @Test
    void posterOnlyTextFieldsAreRefusedOnIllustrations() throws Exception {
        ObjectNode doc = (ObjectNode) JSON.readTree("{\"layers\":[{\"id\":\"L1\",\"title\":\"Slide 1\",\"sceneGraph\":{\"root\":\"root\",\"nodes\":{"
                + "\"root\":{\"id\":\"root\",\"type\":\"root\",\"children\":[\"t1\"],\"properties\":{}},"
                + "\"t1\":{\"id\":\"t1\",\"type\":\"text\",\"parent\":\"root\",\"children\":[],\"transform\":{\"x\":0,\"y\":0},\"properties\":{\"text\":\"hi\",\"fontSize\":16}}}}}]}");
        ObjectNode g = SceneOps.graphFor(doc, false, null);
        for (String f : new String[] {"\"lineHeight\":1.5", "\"verticalAlign\":\"middle\"", "\"listStyle\":\"bullet\"", "\"textDecoration\":\"underline\"", "\"align\":\"justify\""}) {
            assertThrows(McpToolException.class, () -> SceneOps.updateNode(g, false, update("{\"nodeId\":\"t1\"," + f + "}")), f);
        }
        SceneOps.updateNode(g, false, update("{\"nodeId\":\"t1\",\"fontStyle\":\"italic\",\"align\":\"center\"}"));
        assertEquals("italic", g.at("/nodes/t1/properties/fontStyle").asText(), "illustration text keeps its own names and may be italic");
    }

    @Test
    void postersCannotLoseNodesThroughMcp() throws Exception {
        ObjectNode g = SceneOps.graphFor(posterDoc(), true, null);
        assertThrows(McpToolException.class, () -> SceneOps.removeNode(g, true, "h1"));
    }

    @Test
    void aPosterWithoutContentGivesAHelpfulError() {
        assertThrows(McpToolException.class, () -> SceneOps.graphFor(JSON.createObjectNode(), true, null));
    }

    // ---- removing -----------------------------------------------------------------------------------------

    @Test
    void removingANodeRemovesItsDescendantsAndDetachesItFromTheParent() throws Exception {
        String parent = add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}");
        String keep = add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}");
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        ObjectNode child = JSON.createObjectNode();
        child.put("id", "child").put("type", "rect").put("parent", parent);
        child.putArray("children");
        child.putObject("properties");
        nodes.set("child", child);
        ((com.fasterxml.jackson.databind.node.ArrayNode) node(parent).get("children")).add("child");

        assertEquals(2, SceneOps.removeNode(graph, false, parent));
        assertTrue(nodes.path(parent).isMissingNode());
        assertTrue(nodes.path("child").isMissingNode());
        assertFalse(nodes.path(keep).isMissingNode());
        String rootChildren = graph.at("/nodes/" + graph.get("root").asText() + "/children").toString();
        assertFalse(rootChildren.contains(parent));
        assertTrue(rootChildren.contains(keep));
    }

    @Test
    void theRootAndLockedSubtreesCannotBeRemoved() throws Exception {
        assertThrows(McpToolException.class, () -> SceneOps.removeNode(graph, false, graph.get("root").asText()));
        String id = add("{\"kind\":\"rect\",\"x\":0,\"y\":0,\"width\":10,\"height\":10}");
        ((ObjectNode) node(id).get("properties")).put("locked", true);
        assertThrows(McpToolException.class, () -> SceneOps.removeNode(graph, false, id));
        assertFalse(node(id) == null || node(id).isMissingNode(), "still there");
        assertThrows(McpToolException.class, () -> SceneOps.removeNode(graph, false, "missing"));
    }

    // ---- listing ------------------------------------------------------------------------------------------

    @Test
    void listNodesReportsTopLeftCoordinatesAndPaginates() throws Exception {
        add("{\"kind\":\"circle\",\"x\":100,\"y\":100,\"width\":50,\"height\":50}");
        add("{\"kind\":\"text\",\"x\":1,\"y\":2,\"text\":\"" + "t".repeat(500) + "\"}");
        add("{\"kind\":\"rect\",\"x\":3,\"y\":4,\"width\":5,\"height\":6}");
        var all = SceneOps.listNodes(graph, 0, 100);
        assertEquals(3, all.size());
        assertEquals(100, all.get(0).get("x").asDouble(), "centre-anchored circle is reported by its top-left");
        assertTrue(all.get(1).get("text").asText().length() <= 121, "text is clipped");
        assertEquals(1, SceneOps.listNodes(graph, 2, 100).size());
        assertEquals(2, SceneOps.listNodes(graph, 0, 2).size());
        assertEquals(3, SceneOps.contentNodeCount(graph));
    }

    @Test
    void theEditedDocumentRoundTripsThroughJson() throws Exception {
        add("{\"kind\":\"rect\",\"x\":1,\"y\":2,\"width\":3,\"height\":4}");
        add("{\"kind\":\"text\",\"x\":1,\"y\":2,\"text\":\"é ü 日本\"}");
        JsonNode back = JSON.readTree(JSON.writeValueAsBytes(doc));
        assertEquals(doc, back);
    }
}
