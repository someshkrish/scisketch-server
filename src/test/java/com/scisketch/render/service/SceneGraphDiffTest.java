package com.scisketch.render.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SceneGraphDiffTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode doc(String json) throws Exception {
        return JSON.readTree(json);
    }

    private static final String BASE = """
            {"name":"Fig","width":960,"layers":[
              {"id":"s1","title":"Intro","colour":"#fff","sceneGraph":{"root":"r1","nodes":{
                "r1":{"id":"r1","type":"root","parent":null,"children":["a","b"]},
                "a":{"id":"a","type":"rect","parent":"r1","children":[],"properties":{"fill":"#111","width":50},"metadata":{"modifiedAt":"2026-01-01"}},
                "b":{"id":"b","type":"text","parent":"r1","children":[],"properties":{"text":"hello"}}}}},
              {"id":"s2","title":"Results","sceneGraph":{"root":"r2","nodes":{"r2":{"id":"r2","type":"root","parent":null,"children":[]}}}}]}""";

    @Test
    void theTextListsSlidesInOrderAndObjectsDepthFirstWithSortedProperties() throws Exception {
        String text = SceneGraphText.render(doc(BASE), null);
        assertThat(text).startsWith("document\n  name: \"Fig\"\n  width: 960\n=== slide s1 \"Intro\" ===");
        assertThat(text.indexOf("node r1 root")).isLessThan(text.indexOf("node a rect parent=r1")).isLessThan(text.indexOf("node b text parent=r1"));
        assertThat(text.indexOf("=== slide s1")).isLessThan(text.indexOf("=== slide s2"));
        assertThat(text).contains("  properties.fill: \"#111\"\n  properties.width: 50");
        assertThat(text).as("bookkeeping timestamps are not content").doesNotContain("modifiedAt");
    }

    @Test
    void aSlideFilterKeepsOnlyThatSlideAndDropsTheDocumentHeader() throws Exception {
        String text = SceneGraphText.render(doc(BASE), "s2");
        assertThat(text).contains("=== slide s2 \"Results\" ===").doesNotContain("document").doesNotContain("slide s1");
        assertThat(SceneGraphText.hasSlide(doc(BASE), "s2")).isTrue();
        assertThat(SceneGraphText.hasSlide(doc(BASE), "nope")).isFalse();
    }

    @Test
    void objectsNothingPointsAtAreStillShown() throws Exception {
        String text = SceneGraphText.render(doc("{\"layers\":[{\"id\":\"s\",\"sceneGraph\":{\"root\":\"r\",\"nodes\":{"
                + "\"r\":{\"id\":\"r\",\"type\":\"root\",\"children\":[]},\"lost\":{\"id\":\"lost\",\"type\":\"circle\",\"parent\":\"r\"}}}}]}"), null);
        assertThat(text).contains("node lost circle parent=r");
    }

    @Test
    void aVeryLongLineIsShortenedButStillChangesWhenItsEndChanges() throws Exception {
        String longA = "x".repeat(400) + "A";
        String longB = "x".repeat(400) + "B";
        String json = "{\"layers\":[{\"id\":\"s\",\"sceneGraph\":{\"root\":\"r\",\"nodes\":{\"r\":{\"id\":\"r\",\"type\":\"root\",\"children\":[\"n\"]},"
                + "\"n\":{\"id\":\"n\",\"type\":\"text\",\"parent\":\"r\",\"properties\":{\"text\":\"%s\"}}}}}]}";
        String a = SceneGraphText.render(doc(json.formatted(longA)), null);
        String b = SceneGraphText.render(doc(json.formatted(longB)), null);
        assertThat(a.lines().allMatch(l -> l.length() <= SceneGraphText.MAX_LINE)).isTrue();
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void theDiffNamesTheChangedObjectAndOnlyThatOne() throws Exception {
        String before = SceneGraphText.render(doc(BASE), null);
        String after = SceneGraphText.render(doc(BASE.replace("\"width\":50", "\"width\":80").replace("\"hello\"", "\"hello world\"")), null);
        String diff = SceneGraphDiff.unified("rev:a", "rev:b", before, after);

        assertThat(diff).startsWith("--- rev:a\n+++ rev:b\n@@");
        assertThat(diff).contains("-  properties.width: 50\n+  properties.width: 80")
                .contains("-  properties.text: \"hello\"\n+  properties.text: \"hello world\"")
                .contains("node a rect parent=r1").contains("node b text parent=r1");
        assertThat(diff).doesNotContain("-  properties.fill").doesNotContain("-=== slide").doesNotContain("+=== slide");
        assertThat(SceneGraphDiff.countChanges(diff)).containsExactly(2, 2);
    }

    @Test
    void identicalDocumentsGiveNoDiff() throws Exception {
        String t = SceneGraphText.render(doc(BASE), null);
        assertThat(SceneGraphDiff.unified("a", "b", t, t)).isEmpty();
    }

    @Test
    void anAddedAndARemovedObjectShowUpAsWholeNodes() throws Exception {
        String after = BASE.replace("\"children\":[\"a\",\"b\"]", "\"children\":[\"b\"]")
                .replace("\"a\":{\"id\":\"a\",\"type\":\"rect\",\"parent\":\"r1\",\"children\":[],\"properties\":{\"fill\":\"#111\",\"width\":50},\"metadata\":{\"modifiedAt\":\"2026-01-01\"}},", "");
        String diff = SceneGraphDiff.unified("a", "b", SceneGraphText.render(doc(BASE), null), SceneGraphText.render(doc(after), null));
        assertThat(diff).contains("-node a rect parent=r1").contains("-  properties.fill: \"#111\"").contains("-  children: [\"a\",\"b\"]")
                .contains("+  children: [\"b\"]");
    }
}
