package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GraphGuideMcpToolsTest {
    private final GraphGuideMcpTools tools = new GraphGuideMcpTools();

    @SuppressWarnings("unchecked")
    private Map<String, Object> call(String json) throws Exception {
        McpTool tool = tools.tools().get(0);
        return (Map<String, Object>) tool.handler().call(new McpCaller("u1", "tok1", "test key"), ToolArgs.parse(tool.args(), new ObjectMapper().readTree(json)));
    }

    @Test
    void theToolIsReadOnlyNeedsGraphReadAndSplitsIntoTheNamedSections() throws Exception {
        McpTool tool = tools.tools().get(0);
        assertThat(tool.name()).isEqualTo("get_graph_guide");
        assertThat(tool.readOnly()).isTrue();
        assertThat(tool.scope()).isEqualTo("graph:read");
        assertThat(tool.description()).contains("READ THIS FIRST", "role", "brief", "charts", "settings", "design", "build", "limits", "checklist", "messages");
        Map<String, Object> all = call("{}");
        assertThat(all.get("guideVersion")).isEqualTo("1.0");
        String settings = (String) call("{\"section\":\"settings\"}").get("text");
        assertThat(settings).startsWith("## 3.").contains("Text & Labels", "Fonts Style", "Color Palette", "Legend", "Background & Grid").doesNotContain("## 4.");
    }

    @Test
    void theGuideDocumentsEveryArgumentChartTypeAndPaletteTheToolsAccept() throws Exception {
        String text = (String) call("{}").get("text");
        assertThat(text.length()).isLessThan(McpProtocol.MAX_RESULT_CHARS);
        // a style argument the guide never mentions is a setting the agent will never use
        for (String arg : GraphMcpTools.styleArgNames()) assertThat(text).as("style argument " + arg).contains("`" + arg + "`");
        for (String type : GraphMcpTools.CHART_TYPES) assertThat(text).as("chart type " + type).contains("`" + type + "`");
        for (String id : GraphPalettes.ids()) assertThat(text).as("palette " + id).contains("`" + id + "`");
        for (String pos : GraphMcpTools.LEGEND_POSITIONS) {
            if (pos.contains("_")) continue;   // the 17 placements are documented as the two patterns inside_<..>_<..> / outside_<..>_<..>
            assertThat(text).as("legend position " + pos).contains("`" + pos + "`");
        }
        for (String tool : new String[] {"create_graph", "update_graph", "render_graph", "list_datasets", "get_dataset_columns", "create_dataset", "add_poster_image", "list_graphs"}) {
            assertThat(text).as(tool).contains(tool);
        }
    }

    @Test
    void theEditorsSliderRangesInTheGuideMatchTheToolLimits() throws Exception {
        String text = (String) call("{}").get("text");
        assertThat(text).contains("8 to 24", "7 to 20", "6 to 18");
        assertThat(text).contains("`titleFontSize` (8 to 24)", "`axisFontSize` (7 to 20)", "`tickFontSize` (6 to 18)");
    }
}
