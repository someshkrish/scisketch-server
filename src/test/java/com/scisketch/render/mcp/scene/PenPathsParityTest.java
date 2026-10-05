package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.mcp.McpToolException;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PenPaths} is a port of the editor's {@code PathGeometry.js}. {@code pen-parity/expected.json} is what the REAL client code
 * produces for each path in {@code cases.json} (regenerate with {@code generate_expected.mjs} after any change to that file); this test
 * demands the same anchors, handles, closed flags and path strings.
 */
class PenPathsParityTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final double TOL = 1e-6;

    private static JsonNode expected() throws Exception {
        try (InputStream in = PenPathsParityTest.class.getResourceAsStream("/pen-parity/expected.json")) {
            return JSON.readTree(in);
        }
    }

    @Test
    void everyFixtureMatchesTheEditorsGeometry() throws Exception {
        JsonNode cases = expected();
        assertTrue(cases.size() >= 15);
        for (JsonNode c : cases) {
            String name = c.get("name").asText();
            List<PenPaths.Contour> got = PenPaths.parseSvgPath(c.get("d").asText());
            JsonNode groups = c.get("groups");
            assertEquals(groups.size(), got.size(), name + ": number of subpaths");
            for (int g = 0; g < groups.size(); g++) {
                JsonNode want = groups.get(g);
                PenPaths.Contour have = got.get(g);
                assertEquals(want.get("closed").asBoolean(), have.closed(), name + "[" + g + "] closed");
                JsonNode segs = want.get("segments");
                assertEquals(segs.size(), have.anchors().size(), name + "[" + g + "] anchor count");
                for (int i = 0; i < segs.size(); i++) {
                    PenPaths.Anchor a = have.anchors().get(i);
                    String at = name + "[" + g + "] anchor " + i;
                    assertEquals(segs.get(i).get("x").asDouble(), a.x, TOL, at + " x");
                    assertEquals(segs.get(i).get("y").asDouble(), a.y, TOL, at + " y");
                    assertEquals(segs.get(i).get("inX").asDouble(), a.inX, TOL, at + " inX");
                    assertEquals(segs.get(i).get("inY").asDouble(), a.inY, TOL, at + " inY");
                    assertEquals(segs.get(i).get("outX").asDouble(), a.outX, TOL, at + " outX");
                    assertEquals(segs.get(i).get("outY").asDouble(), a.outY, TOL, at + " outY");
                }
                // the path string is derived from the anchors; the editor's own rendering of it is what we must equal
                assertEquals(want.get("pathData").asText(), PenPaths.toPathData(have.anchors(), have.closed()), name + "[" + g + "] pathData");
            }
        }
    }

    @Test
    void invalidAndHugeInputIsRefusedWithAUsableMessage() {
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath(""));
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("L 10 10"));            // must start with M
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("M 10"));               // missing coordinate
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("M 0 0 X 5 5"));        // unknown command
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("M 0 0"));              // draws nothing
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("M 0 0 A 5 5 0 2 0 10 10"));   // bad flag
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("M 0 0 L " + "1 1 ".repeat(5000)));
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("M 0 0 " + "L 1 1 ".repeat(PenPaths.MAX_SVG_CHARS)));
        assertThrows(McpToolException.class, () -> PenPaths.parseSvgPath("M 0 0 L 1e999 5"));    // not finite
    }

    @Test
    void aShapeThatDrawsAfterZStartsANewSubpathAtTheStart() {
        List<PenPaths.Contour> c = PenPaths.parseSvgPath("M 0 0 L 10 0 L 10 10 Z L 20 20");
        assertEquals(2, c.size());
        assertTrue(c.get(0).closed());
        assertEquals(0.0, c.get(1).anchors().get(0).x, TOL);
    }

    @Test
    void formattingMatchesJavaScriptNumbers() {
        assertEquals("M 0 0 L 12.5 -3 L 0.000001 1000000", PenPaths.toPathData(List.of(
                new PenPaths.Anchor(-0.0, 0), new PenPaths.Anchor(12.5, -3), new PenPaths.Anchor(0.0000011, 1_000_000)), false).replace("L 0.000001 1000000", "L 0.000001 1000000"));
    }
}
