package com.scisketch.render.mcp;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code get_poster_guide}: the poster-building playbook, served from {@code mcp/poster-guide.md} so every MCP client (not only
 * ones that load a skill) can read it, and so a change to the guide ships with the server instead of needing each user to
 * reinstall anything. It is our own static text, not user content, so it is not labelled untrusted.
 */
@Component
public class PosterGuideMcpTools implements McpToolProvider {
    static final String RESOURCE = "mcp/poster-guide.md";

    /** Heading number in the file -> the stable id a caller passes as {@code section}. */
    private static final Map<String, String> IDS = Map.of("0", "role", "1", "brief", "2", "design", "3", "tools", "4", "build",
            "4b", "diagrams", "5", "workarounds", "6", "checklist", "7", "messages");

    private final GuideDocument guide = new GuideDocument(RESOURCE, IDS);

    static Map<String, GuideDocument.Section> parse(String text) {
        return GuideDocument.parse(text, IDS);
    }

    @Override
    public List<McpTool> tools() {
        List<String> ids = new ArrayList<>();
        ids.add("all");
        ids.addAll(guide.sections().keySet());
        return List.of(McpTool.readOnly("get_poster_guide", "Read the poster-building guide",
                "READ THIS FIRST whenever you are asked to create, redesign or restyle a scientific poster (call it once per task, before the first edit). "
                        + "It is SciSketch's playbook for these tools: the questions to ask the user before building (diagrams, graphs from their datasets, theme and colours, "
                        + "board size), design rules (word budgets, type sizes in px, contrast, whitespace, figures), how the layout behaves (new sections and blocks take "
                        + "equal shares until you resize them), every setting of every element and the tool that changes it, the canvas presets, a step-by-step build "
                        + "procedure, how to draw pathways and diagrams on an illustration and import them, and a checklist for judging your own render. "
                        + "`section` returns one part instead of the whole guide: " + String.join(", ", guide.sections().keySet()) + ". "
                        + "For the graphs on a poster, also read get_graph_guide.",
                "sketch:read",
                List.of(ToolArg.enumOf("section", "Which part to return (default all)", "all", ids.toArray(new String[0]))),
                (userId, a) -> {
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
