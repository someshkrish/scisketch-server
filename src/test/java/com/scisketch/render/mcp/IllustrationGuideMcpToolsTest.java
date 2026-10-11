package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IllustrationGuideMcpToolsTest {
    private final IllustrationGuideMcpTools guide = new IllustrationGuideMcpTools();

    @SuppressWarnings("unchecked")
    private Map<String, Object> call(String argsJson) throws Exception {
        McpTool tool = guide.tools().get(0);
        return (Map<String, Object>) tool.handler().call(new McpCaller("u1", "tok1", "test key"), ToolArgs.parse(tool.args(), new ObjectMapper().readTree(argsJson)));
    }

    @Test
    void theToolIsAReadOnlyGuideWithAllItsSections() {
        McpTool tool = guide.tools().get(0);
        assertThat(tool.name()).isEqualTo("get_illustration_guide");
        assertThat(tool.readOnly()).isTrue();
        assertThat(tool.scope()).isEqualTo("sketch:read");
        assertThat(tool.description()).contains("READ THIS FIRST", "role", "brief", "structure", "design", "tools", "build", "revisions", "quirks", "checklist", "messages");
    }

    @Test
    void theGuideFitsInOneToolResultAndSaysADeckHasATitleAndAClosingSlide() throws Exception {
        String text = (String) call("{}").get("text");
        assertThat(text.length()).isLessThan(McpProtocol.MAX_RESULT_CHARS);
        assertThat(text).contains("title slide first", "closing slide last", "duplicate_slide");
    }

    @Test
    void theGuideTellsTheModelToBuildOnTheLatestOrNamedRevision() throws Exception {
        String revisions = (String) call("{\"section\":\"revisions\"}").get("text");
        assertThat(revisions).contains("list_revisions", "restore_revision", "create_revision", "latest", "Do not rebuild from scratch");
    }
}
