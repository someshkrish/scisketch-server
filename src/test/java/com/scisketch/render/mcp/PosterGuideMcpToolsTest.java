package com.scisketch.render.mcp;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PosterGuideMcpToolsTest {
    private final PosterGuideMcpTools guide = new PosterGuideMcpTools();

    @Test
    void theShippedGuideSplitsIntoTheNamedSections() {
        McpTool tool = guide.tools().get(0);
        assertThat(tool.name()).isEqualTo("get_poster_guide");
        assertThat(tool.readOnly()).isTrue();
        assertThat(tool.scope()).isEqualTo("sketch:read");
        assertThat(tool.description()).contains("READ THIS FIRST", "role", "brief", "design", "tools", "build", "diagrams", "workarounds", "checklist", "messages");
    }

    @Test
    void sectionsAreSplitOnTheirNumberedHeadings() {
        Map<String, GuideDocument.Section> s = PosterGuideMcpTools.parse("# Title\n\nintro\n\n## 0. Role\nyou are\n\n## 3. Tools and how\nuse\n### 3.1 sub\nmore\n\n## 4b. Diagrams\ndraw\n");
        assertThat(s.keySet()).containsExactly("role", "tools", "diagrams");
        assertThat(s.get("tools").text()).startsWith("## 3. Tools and how").contains("### 3.1 sub", "more").doesNotContain("draw");
        assertThat(s.get("role").text()).doesNotContain("intro");
        assertThat(s.get("diagrams").title()).isEqualTo("Diagrams");
    }

    @Test
    void theGuideFitsInOneToolResultAndNamesEveryPosterTool() throws Exception {
        Object result = guide.tools().get(0).handler().call(new McpCaller("u1", "tok1", "test key"), ToolArgs.parse(guide.tools().get(0).args(), new com.fasterxml.jackson.databind.ObjectMapper().readTree("{}")));
        @SuppressWarnings("unchecked") String text = (String) ((Map<String, Object>) result).get("text");
        assertThat(text.length()).isLessThan(McpProtocol.MAX_RESULT_CHARS);
        // a guide that mentions a tool that does not exist (or forgets one that does) would mislead the model
        for (String tool : new String[] {"add_poster_section", "add_poster_text", "add_poster_image", "add_poster_header", "attach_poster_caption", "style_poster", "style_poster_node",
                "update_nodes", "set_poster_canvas", "set_poster_background_image", "get_poster_settings", "resize_poster_sections", "resize_poster_blocks",
                "remove_poster_node", "render_poster", "create_dataset", "create_graph", "add_shapes", "render_slide"}) {
            assertThat(text).as(tool).contains(tool);
        }
    }
}
