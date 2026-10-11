package com.scisketch.render.mcp;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code get_graph_guide}: the graph-building playbook (choosing a chart type, mapping columns, every setting of the graph editor's
 * style panel and the tool argument that sets it, design rules, a build procedure), served from {@code mcp/graph-guide.md}.
 * Same mechanism and rationale as {@link PosterGuideMcpTools}.
 */
@Component
public class GraphGuideMcpTools implements McpToolProvider {
    static final String RESOURCE = "mcp/graph-guide.md";

    private static final Map<String, String> IDS = Map.of("0", "role", "1", "brief", "2", "charts", "3", "settings", "4", "design",
            "5", "build", "6", "limits", "7", "checklist", "8", "messages");

    private final GuideDocument guide = new GuideDocument(RESOURCE, IDS);

    @Override
    public List<McpTool> tools() {
        List<String> ids = new ArrayList<>();
        ids.add("all");
        ids.addAll(guide.sections().keySet());
        return List.of(McpTool.readOnly("get_graph_guide", "Read the graph-building guide",
                "READ THIS FIRST whenever you are asked to create, restyle or fix a graph (call it once per task, before create_graph). It is SciSketch's playbook: "
                        + "the questions to ask the user (comparison, columns, where the graph will be used, colours), how to choose among the chart types and which "
                        + "columns each needs, EVERY setting of the graph editor's style panel (text and labels, fonts, colour palette and mono themes, legend, background "
                        + "and grid) with the create_graph / update_graph argument that sets it, design rules for journals, slides and posters (Arial-style type, sizes, "
                        + "colour-blind-safe colours, one colour for one series), a build-and-check procedure with render_graph, and the limits. `section` returns one part: "
                        + String.join(", ", guide.sections().keySet()) + ".",
                "graph:read",
                List.of(ToolArg.enumOf("section", "Which part to return (default all)", "all", ids.toArray(new String[0]))),
                (caller, a) -> {
                    String wanted = a.str("section");
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("guideVersion", guide.version());
                    out.put("section", wanted);
                    List<Map<String, String>> index = new ArrayList<>();
                    guide.sections().values().forEach(s -> index.add(Map.of("id", s.id(), "title", s.title())));
                    out.put("sections", index);
                    out.put("text", "all".equals(wanted) ? guide.full() : guide.sections().get(wanted).text());
                    return out;
                }));
    }
}
