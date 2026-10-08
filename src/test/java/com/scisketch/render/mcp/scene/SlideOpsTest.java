package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.McpToolException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlideOpsTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private ObjectNode doc;

    private static String slide(String id, String title, String extraNodes, String children) throws Exception {
        return "{\"id\":\"" + id + "\",\"order\":0,\"title\":\"" + title + "\",\"active\":false,\"colour\":\"#FFFFFF\",\"width\":960,\"height\":672,"
                + "\"sceneGraph\":{\"root\":\"" + id + "-root\",\"nodes\":{\"" + id + "-root\":{\"id\":\"" + id + "-root\",\"type\":\"root\",\"parent\":null,\"children\":[" + children + "]}" + extraNodes + "}}}";
    }

    @BeforeEach
    void setUp() throws Exception {
        String s1 = slide("a", "One", ",\"r1\":{\"id\":\"r1\",\"type\":\"rect\",\"parent\":\"a-root\",\"children\":[],\"transform\":{\"x\":10,\"y\":20}},"
                + "\"g1\":{\"id\":\"g1\",\"type\":\"group\",\"parent\":\"a-root\",\"children\":[\"c1\"],\"transform\":{\"x\":100,\"y\":50}},"
                + "\"c1\":{\"id\":\"c1\",\"type\":\"path\",\"parent\":\"g1\",\"children\":[],\"transform\":{\"x\":5,\"y\":5}}", "\"r1\",\"g1\"");
        doc = (ObjectNode) JSON.readTree("{\"name\":\"Deck\",\"version\":\"2.0\",\"colour\":\"#FFFFFF\",\"width\":960,\"height\":672,\"layers\":["
                + s1 + "," + slide("b", "Two", "", "") + "," + slide("c", "Three", "", "") + "," + slide("d", "Four", "", "") + "]}");
    }

    private List<String> ids() {
        List<String> out = new ArrayList<>();
        doc.get("layers").forEach(l -> out.add(l.get("id").asText()));
        return out;
    }

    @Test
    void slidesMoveByPositionOrDirectionAndKeepOrderInSync() {
        assertEquals(1, SlideOps.move(doc, "c", null, "beginning"));
        assertEquals(List.of("c", "a", "b", "d"), ids());
        assertEquals(4, SlideOps.move(doc, "c", 4, null));
        assertEquals(List.of("a", "b", "d", "c"), ids());
        assertEquals(2, SlideOps.move(doc, "d", null, "up"));
        assertEquals(List.of("a", "d", "b", "c"), ids());
        assertEquals(3, SlideOps.move(doc, "d", null, "down"));
        assertEquals(4, SlideOps.move(doc, "a", null, "end"));
        for (int i = 0; i < 4; i++) assertEquals(i, doc.at("/layers/" + i + "/order").asInt(), "order follows position");
    }

    @Test
    void impossibleMovesAreRefusedWithAReason() {
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "a", null, "up"));            // already first
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "d", null, "down"));          // already last
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "b", 2, null));               // already there
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "b", 9, null));
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "b", 0, null));
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "b", null, null));
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "b", 1, "up"));
        assertThrows(McpToolException.class, () -> SlideOps.move(doc, "nope", 1, null));
        assertEquals(List.of("a", "b", "c", "d"), ids());
    }

    @Test
    void aSlideIsRemovedOnlyWithItsExactTitleAndNeverTheLastOne() {
        McpToolException wrong = assertThrows(McpToolException.class, () -> SlideOps.remove(doc, "b", "two"));
        assertTrue(wrong.getMessage().contains("exact title"));
        assertEquals(4, doc.get("layers").size());
        assertEquals("Two", SlideOps.remove(doc, "b", "Two"));
        assertEquals(List.of("a", "c", "d"), ids());
        assertEquals(1, doc.at("/layers/1/order").asInt());
        SlideOps.remove(doc, "c", "Three");
        SlideOps.remove(doc, "d", "Four");
        assertThrows(McpToolException.class, () -> SlideOps.remove(doc, "a", "One"));            // the last slide stays
        assertEquals(List.of("a"), ids());
    }

    @Test
    void aDuplicateHasFreshIdsEverywhereAndTheOriginalIsUntouched() {
        String copyId = SlideOps.duplicate(doc, "a", null, null);
        assertEquals(List.of("a", copyId, "b", "c", "d"), ids());
        JsonNode copy = doc.at("/layers/1");
        assertEquals("One (copy)", copy.get("title").asText());
        assertEquals(copyId + "-root", copy.at("/sceneGraph/root").asText());

        Set<String> own = new HashSet<>();
        copy.at("/sceneGraph/nodes").fieldNames().forEachRemaining(own::add);
        assertEquals(4, own.size());
        Set<String> originals = new HashSet<>();
        doc.at("/layers/0/sceneGraph/nodes").fieldNames().forEachRemaining(originals::add);
        assertTrue(originals.containsAll(Set.of("a-root", "r1", "g1", "c1")), "the original keeps its ids");
        own.forEach(id -> assertFalse(originals.contains(id), id + " must be new"));

        // structure is rewired onto the new ids: root's children, a group's child and every parent pointer
        JsonNode nodes = copy.at("/sceneGraph/nodes");
        for (String id : own) {
            assertEquals(id, nodes.at("/" + id + "/id").asText());
            String parent = nodes.at("/" + id + "/parent").asText("");
            if (!parent.isEmpty() && !nodes.at("/" + id + "/parent").isNull()) assertTrue(own.contains(parent), "parent of " + id);
            for (JsonNode kid : nodes.at("/" + id + "/children")) {
                assertTrue(own.contains(kid.asText()), "child of " + id);
                assertEquals(id, nodes.at("/" + kid.asText() + "/parent").asText());
            }
        }
        assertEquals(2, nodes.at("/" + copyId + "-root/children").size());
        assertEquals(5.0, nodes.at("/" + nodes.at("/" + copyId + "-root/children/1").asText() + "/children").size() == 1 ? 5.0 : -1);   // the group still has its child
        assertEquals(2, doc.at("/layers/2/order").asInt());
        assertNotEquals(doc.at("/layers/0/sceneGraph").toString(), copy.at("/sceneGraph").toString());
    }

    @Test
    void duplicatesCanBePlacedAndAreCapped() {
        SlideOps.duplicate(doc, "b", "Template", 1);
        assertEquals("Template", doc.at("/layers/0/title").asText());
        assertThrows(McpToolException.class, () -> SlideOps.duplicate(doc, "b", null, 99));
        while (doc.get("layers").size() < SceneOps.MAX_SLIDES) SlideOps.duplicate(doc, "b", null, null);
        assertThrows(McpToolException.class, () -> SlideOps.duplicate(doc, "b", null, null));
    }

    @Test
    void backgroundAppliesToOneSlideOrAllAndSetsTheNewSlideDefault() {
        assertEquals(1, SlideOps.setBackground(doc, "b", "#FFF8EC", false));
        assertEquals("#FFF8EC", doc.at("/layers/1/colour").asText());
        assertEquals("#FFFFFF", doc.at("/layers/0/colour").asText());
        assertEquals("#FFF8EC", doc.get("colour").asText());
        assertEquals(4, SlideOps.setBackground(doc, null, "#102030", true));
        for (JsonNode l : doc.get("layers")) assertEquals("#102030", l.get("colour").asText());
        assertThrows(McpToolException.class, () -> SlideOps.setBackground(doc, "nope", "#000000", false));
    }

    @Test
    void resizingSetsOneSizeEverywhereAndShiftsContentAsAsked() {
        SlideOps.resize(doc, null, 1920, 1080, "top-left");
        assertEquals(1920, doc.get("width").asInt());
        for (JsonNode l : doc.get("layers")) {
            assertEquals(1920, l.get("width").asInt());
            assertEquals(1080, l.get("height").asInt());
        }
        assertEquals(10.0, doc.at("/layers/0/sceneGraph/nodes/r1/transform/x").asDouble());      // nothing moved

        SlideOps.resize(doc, null, 960, 540, "center");                                              // 960 smaller, 540 smaller
        assertEquals(10.0 - 480, doc.at("/layers/0/sceneGraph/nodes/r1/transform/x").asDouble());
        assertEquals(20.0 - 270, doc.at("/layers/0/sceneGraph/nodes/r1/transform/y").asDouble());
        assertEquals(5.0, doc.at("/layers/0/sceneGraph/nodes/c1/transform/x").asDouble(), "children move with their group, not on their own");
        assertEquals(100.0 - 480, doc.at("/layers/0/sceneGraph/nodes/g1/transform/x").asDouble());

        SlideOps.resize(doc, null, 1000, 600, "bottom-right");
        assertEquals(10.0 - 480 + 40, doc.at("/layers/0/sceneGraph/nodes/r1/transform/x").asDouble());
    }

    @Test
    void theNineAnchorsMoveContentByTheRightShareOfEachAxis() {
        // from 960x672 to 1060x772: dx = dy = 100
        String[][] cases = {{"top-left", "0", "0"}, {"top-center", "50", "0"}, {"top-right", "100", "0"}, {"middle-left", "0", "50"}, {"center", "50", "50"},
                {"middle-right", "100", "50"}, {"bottom-left", "0", "100"}, {"bottom-center", "50", "100"}, {"bottom-right", "100", "100"}};
        for (String[] c : cases) {
            setUpAgain();
            SlideOps.resize(doc, null, 1060, 772, c[0]);
            assertEquals(10.0 + Double.parseDouble(c[1]), doc.at("/layers/0/sceneGraph/nodes/r1/transform/x").asDouble(), c[0] + " x");
            assertEquals(20.0 + Double.parseDouble(c[2]), doc.at("/layers/0/sceneGraph/nodes/r1/transform/y").asDouble(), c[0] + " y");
        }
        assertEquals(9, SlideOps.KEEP.size());
    }

    private void setUpAgain() {
        try {
            setUp();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void aSingleSlideCanHaveItsOwnSizeWithoutChangingTheOthersOrTheSketch() {
        SlideOps.resize(doc, "c", 1280, 720, "top-left");
        assertEquals(1280, doc.at("/layers/2/width").asInt());
        assertEquals(720, doc.at("/layers/2/height").asInt());
        assertEquals(960, doc.at("/layers/0/width").asInt());
        assertEquals(960, doc.get("width").asInt(), "the sketch-wide size is untouched");
        assertThrows(McpToolException.class, () -> SlideOps.resize(doc, "nope", 800, 600, "top-left"));
    }

    @Test
    void sizesAreBounded() {
        assertThrows(McpToolException.class, () -> SlideOps.resize(doc, null, 50, 600, "top-left"));
        assertThrows(McpToolException.class, () -> SlideOps.resize(doc, null, 600, 20000, "top-left"));
        assertThrows(McpToolException.class, () -> SlideOps.resize(doc, null, 9000, 9000, "top-left"));
        assertThrows(McpToolException.class, () -> SlideOps.resize(doc, null, 600, 600, "middle"));
        assertEquals(960, doc.get("width").asInt());
        assertEquals(9, SlideOps.PRESETS.size());
        assertEquals(1920, SlideOps.PRESETS.get("Presentation 16:9")[0]);
        assertEquals(672, SlideOps.PRESETS.get("Default")[1]);
    }

    @Test
    void theSizeComesFromWhateverTheCanvasBarOffers() {
        assertEquals(new SlideOps.Size(1920, 1080), SlideOps.resolveSize(null, null, null, null, "Presentation 16:9", 960));
        assertEquals(new SlideOps.Size(960, 672), SlideOps.resolveSize(null, null, null, null, "Default", 1500));
        assertEquals(new SlideOps.Size(800, 600), SlideOps.resolveSize(800.0, 600.0, null, null, null, 960));
        // units: 96 px per inch, cm as in the bar
        assertEquals(new SlideOps.Size(816, 1056), SlideOps.resolveSize(8.5, 11.0, "in", null, null, 960));
        assertEquals(new SlideOps.Size(794, 1123), SlideOps.resolveSize(21.0, 29.7, "cm", null, null, 960));
        // an aspect ratio derives the other side, or keeps the current width when none is given
        assertEquals(new SlideOps.Size(1600, 900), SlideOps.resolveSize(1600.0, null, null, "16:9", null, 960));
        assertEquals(new SlideOps.Size(900, 900), SlideOps.resolveSize(null, 900.0, null, "1:1", null, 960));
        assertEquals(new SlideOps.Size(960, 720), SlideOps.resolveSize(null, null, null, "4:3", null, 960));
        assertEquals(new SlideOps.Size(672, 1008), SlideOps.resolveSize(null, null, null, "2:3", null, 672));
        for (Object[] bad : new Object[][] {
                {null, null, null, null, null},                         // nothing
                {800.0, null, null, null, null},                        // one side, no ratio
                {800.0, 600.0, null, "16:9", null},                     // both sides AND a ratio
                {800.0, null, null, null, "A4 Document"},               // preset AND a side
                {800.0, 600.0, "furlong", null, null},
                {null, null, null, "5:1", null},
                {null, null, null, null, "Huge"}}) {
            assertThrows(McpToolException.class, () -> SlideOps.resolveSize((Double) bad[0], (Double) bad[1], (String) bad[2], (String) bad[3], (String) bad[4], 960));
        }
    }
}
