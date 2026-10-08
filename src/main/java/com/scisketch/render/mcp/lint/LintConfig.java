package com.scisketch.render.mcp.lint;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The slide lint rules' tunables and message keys, read from {@code lint/rules.json}: the one definition shared with the client's port of the rules
 * (served at {@code GET /lint/v1/rules}). Loaded once; the file is on the classpath, so a missing or broken one is a build error, not a runtime one.
 */
public final class LintConfig {
    private static final LintConfig INSTANCE = new LintConfig();

    private final JsonNode root;
    private final Map<String, JsonNode> rules = new LinkedHashMap<>();

    private LintConfig() {
        try (InputStream in = new ClassPathResource("lint/rules.json").getInputStream()) {
            root = new ObjectMapper().readTree(in);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to load lint/rules.json", e);
        }
        for (JsonNode r : root.path("rules")) rules.put(r.path("id").asText(), r);
    }

    public static LintConfig get() {
        return INSTANCE;
    }

    /** The whole document, as served to the client. */
    public JsonNode json() {
        return root;
    }

    public double global(String name) {
        return root.path("global").path(name).asDouble();
    }

    public List<String> ruleIds() {
        return List.copyOf(rules.keySet());
    }

    public List<String> severityOrder() {
        List<String> out = new ArrayList<>();
        root.path("global").path("severityOrder").forEach(s -> out.add(s.asText()));
        return out;
    }

    /** A list of strings from the {@code global} section. */
    public List<String> strings(String globalName) {
        List<String> out = new ArrayList<>();
        root.path("global").path(globalName).forEach(s -> out.add(s.asText()));
        return out;
    }

    public double num(String rule, String name) {
        JsonNode v = rules.get(rule).path(name);
        if (!v.isNumber()) throw new IllegalStateException("lint/rules.json: " + rule + "." + name + " is not a number");
        return v.asDouble();
    }

    public String str(String rule, String name) {
        return rules.get(rule).path(name).asText();
    }

    public List<String> strings(String rule, String name) {
        List<String> out = new ArrayList<>();
        rules.get(rule).path(name).forEach(s -> out.add(s.asText()));
        return out;
    }

    /** Every message and advice key the rules may emit; each must exist in all locale bundles. */
    public List<String> allKeys() {
        List<String> out = new ArrayList<>();
        for (JsonNode r : rules.values()) {
            r.path("messages").forEach(k -> out.add(k.asText()));
            r.path("advice").forEach(k -> out.add(k.asText()));
        }
        return out;
    }
}
