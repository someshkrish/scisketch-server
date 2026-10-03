package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SceneGraphSummarizerTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static Map<String, Object> summarize(String json) throws Exception {
        return SceneGraphSummarizer.summarize(JSON.readTree(json));
    }

    @Test
    @SuppressWarnings("unchecked")
    void summarisesARealFormatIllustrationOneNormalisedGraphPerSlide() throws Exception {
        Map<String, Object> out = summarize("""
                {"name":"Cell signalling","width":960,"height":672,"layers":[
                  {"id":"s1","title":"Intro","sceneGraph":{"root":"root","nodes":{
                     "root":{"id":"root","type":"root","children":["t1","r1"]},
                     "t1":{"id":"t1","type":"text","text":"Hello"},
                     "r1":{"id":"r1","type":"rect"}}}},
                  {"id":"s2","title":"Results","sceneGraph":{"root":"root","nodes":{
                     "root":{"type":"root"},"i1":{"type":"image","url":"/api/s3/download/x"}}}}]}""");
        assertEquals(2, out.get("slideCount"));
        assertEquals(3, out.get("totalNodes"), "the structural root node is not counted");
        assertEquals(Map.of("text", 1, "rect", 1, "image", 1), out.get("nodeTypes"));
        assertEquals(1, out.get("imageCount"));
        assertEquals(List.of("Hello"), out.get("textSamples"));
        assertEquals(2, ((Map<String, Object>) ((List<?>) out.get("slides")).get(0)).get("nodeCount"));
        assertEquals(960, out.get("width"));
    }

    @Test
    void summarisesARealFormatPosterWithSubTypesAndPropertiesText() throws Exception {
        Map<String, Object> out = summarize("""
                {"version":"2.0","layoutState":{},"sceneGraph":{"root":"root","nodes":{
                  "root":{"type":"root","children":["sec1"]},
                  "sec1":{"type":"group","subType":"section","children":["h1"]},
                  "h1":{"type":"text","subType":"header","properties":{"text":"Methods"}}}}}""");
        assertEquals(0, out.get("slideCount"));
        assertEquals(2, out.get("totalNodes"));
        assertEquals(Map.of("section", 1, "header", 1), out.get("nodeSubTypes"));
        assertEquals(List.of("Methods"), out.get("textSamples"));
    }

    @Test
    void anEmptyPosterHasZeroContentNodes() throws Exception {
        assertEquals(0, summarize("{\"sceneGraph\":{\"root\":\"root\",\"nodes\":{\"root\":{\"type\":\"root\"}}}}").get("totalNodes"));
    }

    @Test
    void toleratesTheLegacyArrayFormWithNestedChildren() throws Exception {
        Map<String, Object> out = summarize("{\"layers\":[{\"id\":\"s1\",\"nodes\":[{\"type\":\"group\",\"children\":[{\"type\":\"text\",\"text\":\"a\"},{\"type\":\"text\"}]}]}]}");
        assertEquals(Map.of("group", 1, "text", 2), out.get("nodeTypes"));
        assertEquals(3, out.get("totalNodes"));
    }

    @Test
    void isBoundedForHugeGraphs() throws Exception {
        StringBuilder sb = new StringBuilder("{\"layers\":[");
        for (int i = 0; i < 200; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":\"s").append(i).append("\",\"sceneGraph\":{\"nodes\":{\"a\":{\"type\":\"text\",\"text\":\"")
                    .append("t".repeat(5000)).append("\"}}}}");
        }
        Map<String, Object> out = summarize(sb.append("]}").toString());
        assertEquals(200, out.get("slideCount"));
        assertEquals(50, ((List<?>) out.get("slides")).size());
        assertEquals(150, out.get("slidesOmitted"));
        assertTrue(((List<?>) out.get("textSamples")).size() <= 20);
        assertTrue(JSON.writeValueAsString(out).length() < 20_000);
    }

    @Test
    void toleratesJunk() throws Exception {
        for (String junk : new String[] {"null", "5", "\"x\"", "[]", "{}", "{\"layers\":\"no\"}", "{\"layers\":[null,3]}", "{\"sceneGraph\":{\"nodes\":7}}"}) {
            JsonNode n = JSON.readTree(junk);
            assertEquals(0, assertDoesNotThrow(() -> SceneGraphSummarizer.summarize(n)).get("totalNodes"), junk);
        }
    }

    @Test
    void doesNotRecurseForeverOnVeryDeepLegacyTrees() throws Exception {
        StringBuilder open = new StringBuilder();
        for (int i = 0; i < 400; i++) open.append("{\"type\":\"g\",\"children\":[");
        open.append("{\"type\":\"leaf\"}").append("]}".repeat(400));
        JsonNode deep = JSON.readTree("{\"nodes\":[" + open + "]}");
        assertDoesNotThrow(() -> SceneGraphSummarizer.summarize(deep));
    }
}
