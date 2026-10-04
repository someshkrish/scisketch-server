package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Parity between {@link GraphChartRequest} (Java) and the client's {@code graphChartRequest.js} (the original).
 * {@code expected.json} is produced by running the REAL JavaScript over {@code cases.json}
 * (see {@code src/test/resources/graph-parity/generate_expected.mjs}); every case must come out identical here. If this
 * fails after a client change, regenerate the fixtures with that script and update the Java port to match.
 */
class GraphChartRequestParityTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    static Stream<Object[]> cases() throws Exception {
        JsonNode cases = read("cases.json");
        JsonNode expected = read("expected.json");
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            assertEquals(cases.get(i).get("name").asText(), expected.get(i).get("name").asText(), "fixtures out of sync -- regenerate expected.json");
            out.add(new Object[] {cases.get(i).get("name").asText(), cases.get(i), expected.get(i).get("expected")});
        }
        return out.stream();
    }

    private static JsonNode read(String file) throws Exception {
        try (InputStream in = GraphChartRequestParityTest.class.getResourceAsStream("/graph-parity/" + file)) {
            assertNotNull(in, file);
            return JSON.readTree(in);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void javaMatchesTheClientImplementation(String name, JsonNode testCase, JsonNode expected) {
        JsonNode ctx = testCase.get("editContext");
        JsonNode cfg = ctx.get("config");
        List<String> yAxes = new ArrayList<>();
        cfg.path("y_axes").forEach(y -> yAxes.add(y.asText()));
        // mapGraphFromEditContext: `|| ''` / `|| 'long'` defaults and yAxis = y_axes[0]
        GraphChartRequest.Config config = new GraphChartRequest.Config(
                text(cfg, "x_axis", ""), yAxes.isEmpty() ? "" : yAxes.get(0), text(cfg, "grouping", ""),
                text(cfg, "category", ""), text(cfg, "value", ""), text(cfg, "data_layout", "long"), yAxes);

        GraphChartRequest.Result actual = GraphChartRequest.build(ctx.at("/graph/type").asText(), ctx.at("/graph/name").asText(), config,
                cfg.get("style_overrides"), ctx.at("/graph/filters"), rows(testCase.get("rows")));

        if (expected == null || expected.isNull()) {
            assertNull(actual, "the JS returns null here, so must the Java");
            return;
        }
        assertNotNull(actual, "the JS builds a request here, the Java returned null");
        ObjectNode got = JSON.createObjectNode();
        got.put("chartType", actual.chartType());
        got.set("body", actual.body());
        assertSame(expected, got, "$");
    }

    @Test
    void theFixturesCoverEveryChartTypeTheGraphCreatorOffers() throws Exception {
        List<String> covered = new ArrayList<>();
        read("cases.json").forEach(c -> covered.add(c.at("/editContext/graph/type").asText()));
        for (String type : List.of("column", "barh", "box", "violin", "mean_point", "mean_line", "scatter", "doseresponse", "line", "pie", "donut", "heatmap", "well_plate")) {
            assertTrue(covered.contains(type), "no parity fixture for chart type " + type);
        }
        assertTrue(GraphMcpTools.CHART_TYPES.length == 13);
    }

    // ---- JavaScript number semantics used by the port ---------------------------------------------------------

    @Test
    void jsNumberAndStringFollowJavaScript() {
        assertEquals(0.0, GraphChartRequest.jsNumber(""));
        assertEquals(0.0, GraphChartRequest.jsNumber("   "));
        assertEquals(12.0, GraphChartRequest.jsNumber(" 12 "));
        assertEquals(16.0, GraphChartRequest.jsNumber("0x10"));
        assertEquals(100.0, GraphChartRequest.jsNumber("1e2"));
        assertEquals(0.5, GraphChartRequest.jsNumber(".5"));
        assertTrue(Double.isNaN(GraphChartRequest.jsNumber("1d")), "Java would accept a 'd' suffix; JavaScript does not");
        assertTrue(Double.isNaN(GraphChartRequest.jsNumber("NaN")));
        assertTrue(Double.isNaN(GraphChartRequest.jsNumber("oops")));
        assertEquals(Double.POSITIVE_INFINITY, GraphChartRequest.jsNumber("Infinity"));
        assertEquals("3", GraphChartRequest.jsString(3.0, true));
        assertEquals("2.5", GraphChartRequest.jsString(2.5, true));
        assertEquals("undefined", GraphChartRequest.jsString(null, false));
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private static String text(JsonNode n, String field, String dflt) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() || v.asText().isEmpty() ? dflt : v.asText();
    }

    private static List<Map<String, Object>> rows(JsonNode arr) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode r : arr) {
            Map<String, Object> m = new LinkedHashMap<>();
            r.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                m.put(e.getKey(), v.isNull() ? null : v.isNumber() ? (Object) v.doubleValue() : v.isBoolean() ? (Object) v.booleanValue() : v.asText());
            });
            out.add(m);
        }
        return out;
    }

    /** Deep equality; numbers compare by value (1 == 1.0) within a tiny tolerance; object key order is irrelevant. */
    private static void assertSame(JsonNode expected, JsonNode actual, String path) {
        if (expected.isNumber() && actual.isNumber()) {
            double e = expected.doubleValue(), a = actual.doubleValue();
            assertTrue(Math.abs(e - a) <= 1e-9 * Math.max(1, Math.abs(e)), path + ": expected " + e + " but was " + a);
        } else if (expected.isObject()) {
            assertTrue(actual.isObject(), path + ": expected an object, got " + actual.getNodeType());
            List<String> ek = new ArrayList<>(), ak = new ArrayList<>();
            expected.fieldNames().forEachRemaining(ek::add);
            actual.fieldNames().forEachRemaining(ak::add);
            ek.sort(String::compareTo);
            ak.sort(String::compareTo);
            assertEquals(ek, ak, path + ": different keys");
            expected.fields().forEachRemaining(f -> assertSame(f.getValue(), actual.get(f.getKey()), path + "." + f.getKey()));
        } else if (expected.isArray()) {
            assertTrue(actual.isArray(), path + ": expected an array, got " + actual.getNodeType());
            assertEquals(expected.size(), actual.size(), path + ": array length");
            for (int i = 0; i < expected.size(); i++) assertSame(expected.get(i), actual.get(i), path + "[" + i + "]");
        } else {
            assertEquals(expected, actual, path);
        }
    }
}
