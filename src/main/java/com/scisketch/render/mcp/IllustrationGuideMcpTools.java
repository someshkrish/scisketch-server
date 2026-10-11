package com.scisketch.render.mcp;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code get_illustration_guide}: the illustration-deck playbook, served from {@code mcp/illustration-guide.md} like the poster
 * and graph guides, so every MCP client reads the same rules (a deck opens with a title slide and closes with a summary slide,
 * design rules, the build procedure, how to use revisions) and a change ships with the server. Our own static text, not user content.
 */
@Component
public class IllustrationGuideMcpTools implements McpToolProvider {
    static final String RESOURCE = "mcp/illustration-guide.md";

    private static final Map<String, String> IDS = Map.of("0", "role", "1", "brief", "2", "structure", "3", "design", "4", "tools",
            "5", "build", "6", "revisions", "7", "quirks", "8", "checklist", "9", "messages");

    private final GuideDocument guide = new GuideDocument(RESOURCE, IDS);

    @Override
    public List<McpTool> tools() {
        List<String> ids = new ArrayList<>();
        ids.add("all");
        ids.addAll(guide.sections().keySet());
        return List.of(McpTool.readOnly("get_illustration_guide", "Read the illustration-building guide",
                "READ THIS FIRST whenever you are asked to create, extend, redesign or fix an illustration deck (call it once per task, before the first edit). "
                        + "It is SciSketch's playbook for these tools: the questions to ask, how a deck is structured (a title slide first and a closing slide last, "
                        + "one point per content slide), design rules (type sizes in px, margins, contrast, consistency), every illustration tool and how it behaves, a "
                        + "step-by-step build procedure with render and lint checks, how to use revisions (save milestones, and build on the latest or a named revision "
                        + "by restoring it), the known quirks, and a checklist for judging your own renders. `section` returns one part: "
                        + String.join(", ", guide.sections().keySet()) + ". For graphs also read get_graph_guide; for posters get_poster_guide.",
                "sketch:read",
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
