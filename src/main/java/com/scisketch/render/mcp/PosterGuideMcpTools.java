package com.scisketch.render.mcp;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code get_poster_guide}: the poster-building playbook, served from {@code mcp/poster-guide.md} so every MCP client (not only
 * ones that load a skill) can read it, and so a change to the guide ships with the server instead of needing each user to
 * reinstall anything. It is our own static text, not user content, so it is not labelled untrusted.
 *
 * <p>The file is split on its {@code ## <n>. Title} headings so a model can fetch one part. Startup fails if the file is
 * missing or has no sections, rather than serving an empty guide.</p>
 */
@Component
public class PosterGuideMcpTools implements McpToolProvider {
    static final String RESOURCE = "mcp/poster-guide.md";
    private static final Pattern HEADING = Pattern.compile("^## (\\d+b?)\\. (.+)$");
    private static final Pattern VERSION = Pattern.compile("\\(v(\\d+(?:\\.\\d+)*)\\)");

    /** Heading number in the file -> the stable id a caller passes as {@code section}. */
    private static final Map<String, String> IDS = Map.of("0", "role", "1", "brief", "2", "design", "3", "tools", "4", "build",
            "4b", "diagrams", "5", "workarounds", "6", "checklist", "7", "messages");

    record Section(String id, String title, String text) {
    }

    private final String full;
    private final String version;
    private final Map<String, Section> sections;

    public PosterGuideMcpTools() {
        this.full = load();
        Matcher v = VERSION.matcher(full.lines().findFirst().orElse(""));
        this.version = v.find() ? v.group(1) : "unknown";
        this.sections = parse(full);
        if (sections.isEmpty()) throw new IllegalStateException(RESOURCE + " has no '## <n>. Title' sections");
    }

    private static String load() {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (text.isBlank()) throw new IllegalStateException(RESOURCE + " is empty");
            if (text.length() > McpProtocol.MAX_RESULT_CHARS - 2_000) {
                throw new IllegalStateException(RESOURCE + " is too long to return in one tool result (" + text.length() + " chars)");
            }
            return text;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + RESOURCE, e);
        }
    }

    static Map<String, Section> parse(String text) {
        Map<String, Section> out = new LinkedHashMap<>();
        String id = null;
        String title = null;
        StringBuilder body = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            Matcher m = HEADING.matcher(line);
            if (m.matches()) {
                if (id != null) out.put(id, new Section(id, title, body.toString().strip()));
                id = IDS.getOrDefault(m.group(1), "part-" + m.group(1));
                title = m.group(2).strip();
                body = new StringBuilder(line).append('\n');
            } else if (id != null) {
                body.append(line).append('\n');
            }
        }
        if (id != null) out.put(id, new Section(id, title, body.toString().strip()));
        return out;
    }

    @Override
    public List<McpTool> tools() {
        List<String> ids = new ArrayList<>();
        ids.add("all");
        ids.addAll(sections.keySet());
        return List.of(McpTool.readOnly("get_poster_guide", "Read the poster-building guide",
                "READ THIS FIRST whenever you are asked to create, redesign or restyle a scientific poster (call it once per task, before the first edit). "
                        + "It is SciSketch's playbook for these tools: the questions to ask the user before building (diagrams, graphs from their datasets, theme and colours, "
                        + "board size), design rules (word budgets, type sizes in px, contrast, whitespace, figures), how the layout behaves (new sections and blocks take "
                        + "equal shares until you resize them), every setting of every element and the tool that changes it, the canvas presets, a step-by-step build "
                        + "procedure, how to draw pathways and diagrams on an illustration and import them, and a checklist for judging your own render. "
                        + "`section` returns one part instead of the whole guide: " + String.join(", ", sections.keySet()) + ".",
                "sketch:read",
                List.of(ToolArg.enumOf("section", "Which part to return (default all)", "all", ids.toArray(new String[0]))),
                (userId, a) -> {
                    String wanted = a.str("section");
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("guideVersion", version);
                    out.put("section", wanted);
                    List<Map<String, String>> index = new ArrayList<>();
                    sections.values().forEach(s -> index.add(Map.of("id", s.id(), "title", s.title())));
                    out.put("sections", index);
                    out.put("text", "all".equals(wanted) ? full : sections.get(wanted).text());
                    return out;
                }));
    }
}
