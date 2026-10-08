package com.scisketch.render.mcp.lint;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * A fix must actually clear the finding it was offered for (the editor's Fix button moves the finding to "Resolved"; if rescanning still reported it,
 * it would show twice). Over every parity fixture: apply each position fix to the measured geometry (translate the object's box and its texts, the way
 * the editor does), lint again, and the same rule on the same objects must be gone. A rounding that undid its own clearance was exactly the bug this
 * guards against (13.44 px of margin "fixed" to 13).
 */
class LintFixClearsItsFindingTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> POSITION_RULES = Set.of("near-edge", "out-of-bounds", "shape-overlap", "text-overlap");

    @Test
    void movingAnObjectWhereItsFixSaysClearsThatFinding() throws Exception {
        JsonNode fixtures;
        try (InputStream in = new ClassPathResource("lint-parity/fixtures.json").getInputStream()) {
            fixtures = JSON.readTree(in);
        }
        int checked = 0;
        for (JsonNode fx : fixtures) {
            SlideLint.Options options = optionsOf(fx.path("options"));
            SlideLint.Report report = SlideLint.lint(fx.get("layer"), fx.get("measured"), options);
            for (SlideLint.Issue issue : report.issues()) {
                if (!POSITION_RULES.contains(issue.rule()) || issue.updates().size() != 1) continue;
                var u = issue.updates().get(0);
                if (!u.containsKey("x") || !u.containsKey("y") || u.size() != 3) continue;
                ObjectNode measured = fx.get("measured").deepCopy();
                if (!translate(measured, (String) u.get("nodeId"), ((Number) u.get("x")).doubleValue(), ((Number) u.get("y")).doubleValue())) continue;
                SlideLint.Report after = SlideLint.lint(fx.get("layer"), measured, options);
                boolean persists = after.issues().stream().anyMatch(i -> i.rule().equals(issue.rule()) && i.nodeIds().equals(issue.nodeIds()));
                if (persists) fail(fx.get("name").asText() + ": " + issue.rule() + " " + issue.nodeIds() + " still reported after its fix " + u);
                checked++;
            }
        }
        assertTrue(checked > 100, "the fixtures should exercise plenty of position fixes, saw " + checked);
    }

    private static SlideLint.Options optionsOf(JsonNode opt) {
        Set<String> ignore = new HashSet<>();
        opt.path("ignore").forEach(n -> ignore.add(n.asText()));
        SlideLint.Options d = SlideLint.Options.defaults();
        return new SlideLint.Options(opt.has("marginPercent") ? opt.get("marginPercent").asDouble() : d.marginPercent(), opt.has("minFontPx") ? opt.get("minFontPx").asDouble() : d.minFontPx(), ignore);
    }

    /** Moves the node's measured box (and its texts' boxes) so its top-left lands on (x, y). */
    private static boolean translate(ObjectNode measured, String nodeId, double x, double y) {
        for (JsonNode n : measured.get("nodes")) {
            if (!n.get("id").asText().equals(nodeId)) continue;
            JsonNode rect = n.get("rect");
            double dx = x - rect.get("x").asDouble(), dy = y - rect.get("y").asDouble();
            shift((ObjectNode) rect, dx, dy);
            ArrayNode texts = (ArrayNode) n.get("texts");
            for (JsonNode t : texts) shift((ObjectNode) t.get("rect"), dx, dy);
            return true;
        }
        return false;
    }

    private static void shift(ObjectNode rect, double dx, double dy) {
        rect.put("x", rect.get("x").asDouble() + dx);
        rect.put("y", rect.get("y").asDouble() + dy);
    }
}
