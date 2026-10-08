package com.scisketch.render.mcp.lint;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The Java rules (SlideLint, behind the MCP lint_slide tool) and the client's port (scisketch-client .../lint/slideLint.js, behind the editor's
 * lint button) must agree on every issue. {@code lint-parity/generate_expected.mjs} builds the fixture slides (hand-made scenarios + seeded random
 * ones), runs the REAL client code over them and writes expected.json; this test runs the same fixtures through Java and compares rule, severity,
 * node ids, message keys, params, regions and fix updates. After changing either side or lint/rules.json: {@code node generate_expected.mjs}.
 */
class LintParityTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode read(String name) throws Exception {
        try (InputStream in = new ClassPathResource("lint-parity/" + name).getInputStream()) {
            return JSON.readTree(in);
        }
    }

    @Test
    void javaAndClientRulesProduceTheSameIssuesOnEveryFixture() throws Exception {
        JsonNode fixtures = read("fixtures.json");
        JsonNode expected = read("expected.json");
        assertEquals(fixtures.size(), expected.size());
        assertTrue(fixtures.size() > 100);
        Set<String> rulesSeen = new HashSet<>();
        int issueCount = 0;
        for (int i = 0; i < fixtures.size(); i++) {
            JsonNode fx = fixtures.get(i);
            String name = fx.get("name").asText();
            assertEquals(name, expected.get(i).get("name").asText());
            JsonNode opt = fx.path("options");
            Set<String> ignore = new HashSet<>();
            opt.path("ignore").forEach(n -> ignore.add(n.asText()));
            SlideLint.Options options = new SlideLint.Options(opt.has("marginPercent") ? opt.get("marginPercent").asDouble() : SlideLint.Options.defaults().marginPercent(),
                    opt.has("minFontPx") ? opt.get("minFontPx").asDouble() : SlideLint.Options.defaults().minFontPx(), ignore);
            JsonNode actual = JSON.valueToTree(SlideLint.lint(fx.get("layer"), fx.get("measured"), options));
            JsonNode want = expected.get(i).get("expected");

            assertEquals(want.get("width").asInt(), actual.get("width").asInt(), name + " width");
            assertEquals(want.get("height").asInt(), actual.get("height").asInt(), name + " height");
            assertEquals(want.get("objects").asInt(), actual.get("objects").asInt(), name + " objects");
            assertEquals(want.get("omitted").asInt(), actual.get("omitted").asInt(), name + " omitted");
            JsonNode wantIssues = want.get("issues"), gotIssues = actual.get("issues");
            assertEquals(summary(wantIssues), summary(gotIssues), name + ": issues differ");
            if (name.equals("clean") || name.equals("empty")) assertEquals(0, gotIssues.size(), name + " must have no issues");
            for (int k = 0; k < wantIssues.size(); k++) {
                assertSame(wantIssues.get(k), gotIssues.get(k), name + " issue " + k + " (" + wantIssues.get(k).get("rule").asText() + ")");
                rulesSeen.add(wantIssues.get(k).get("rule").asText());
                issueCount++;
            }
        }
        assertEquals(new HashSet<>(SlideLint.RULES), rulesSeen, "every rule must be exercised by at least one fixture");
        assertTrue(issueCount > 500);
    }

    /** rule + severity + node ids per issue, for a readable first failure. */
    private static List<String> summary(JsonNode issues) {
        List<String> out = new java.util.ArrayList<>();
        issues.forEach(i -> out.add(i.get("rule").asText() + "/" + i.get("severity").asText() + "/" + i.get("nodeIds")));
        return out;
    }

    private static void assertSame(JsonNode want, JsonNode got, String where) {
        // Java's record has "adviceKey": null where the client has null too; "region" null likewise.
        Iterator<String> names = want.fieldNames();
        while (names.hasNext()) {
            String f = names.next();
            same(want.get(f), got.get(f), where + "." + f);
        }
        assertEquals(want.size(), got.size(), where + ": field sets differ");
    }

    private static void same(JsonNode want, JsonNode got, String where) {
        if (got == null) {
            fail(where + ": missing in Java");
            return;
        }
        if (want.isNumber() && got.isNumber()) {
            double a = want.asDouble(), b = got.asDouble();
            assertTrue(Math.abs(a - b) <= 1e-6 + 1e-9 * Math.abs(a), where + ": " + a + " vs " + b);
        } else if (want.isObject()) {
            assertTrue(got.isObject(), where + ": not an object");
            assertEquals(names(want), names(got), where + ": keys differ");
            want.fieldNames().forEachRemaining(f -> same(want.get(f), got.get(f), where + "." + f));
        } else if (want.isArray()) {
            assertTrue(got.isArray(), where + ": not an array");
            assertEquals(want.size(), got.size(), where + ": length");
            for (int i = 0; i < want.size(); i++) same(want.get(i), got.get(i), where + "[" + i + "]");
        } else {
            assertEquals(want, got, where);
        }
    }

    private static Set<String> names(JsonNode o) {
        Set<String> s = new java.util.TreeSet<>();
        o.fieldNames().forEachRemaining(s::add);
        return s;
    }
}
