package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.mcp.lint.LintAnnotator;
import com.scisketch.render.mcp.lint.LintConfig;
import com.scisketch.render.mcp.lint.LintMessages;
import com.scisketch.render.mcp.lint.SlideLint;
import com.scisketch.render.service.PlatformRenderClient;
import com.scisketch.render.service.TranslationCatalog;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;

/**
 * {@code lint_slide}: a layout and legibility check of one illustration slide, run on what the renderer actually drew (true object bounds, wrapped
 * text, draw order, the colour behind each text), so it finds what a model otherwise only notices by looking at a render, repeatedly: text clipped or
 * overlapping or spilling out of its card, unreadable contrast, tiny fonts, arrows that point at nothing. Rules are {@link SlideLint}; the measuring is
 * done by the platform's headless renderer ({@code window.scisketchExport.measureSlide}). Read-only: it suggests fixes in {@code update_nodes} arguments
 * and never changes the sketch.
 */
@Component
public class LintMcpTools implements McpToolProvider {
    private static final int PICTURE_WIDTH = 1100;

    private final RenderMcpTools renders;
    private final PlatformRenderClient platform;
    private final ObjectMapper mapper;
    private final TranslationCatalog translations;

    public LintMcpTools(RenderMcpTools renders, PlatformRenderClient platform, ObjectMapper mapper, TranslationCatalog translations) {
        this.renders = renders;
        this.platform = platform;
        this.mapper = mapper;
        this.translations = translations;
    }

    @Override
    public List<McpTool> tools() {
        return List.of(McpTool.readOnly("lint_slide", "Check a slide for layout and readability problems",
                "Check one illustration slide the way a careful designer would, on what is really drawn: objects cut off by the canvas edge, text overlapping other "
                        + "text, text hidden behind a shape, text spilling out of its card, low contrast (measured against the colour actually behind it), fonts too "
                        + "small, arrows that touch nothing, text squeezed into a narrow column, leftover placeholder text, partly overlapping boxes, almost-aligned "
                        + "edges, too many fonts. Each issue says what is wrong, which node ids, and where possible the exact fix as `update_nodes` arguments. Errors will "
                        + "look broken; warnings probably will; info is polish. Run it after building or changing a slide and fix errors until none remain. With "
                        + "annotate=yes (default) you also get the slide picture with each problem boxed and numbered like the issue list. Never changes the sketch. "
                        + "Rules: " + String.join(", ", SlideLint.RULES) + ". " + NOTE_UNTRUSTED,
                "sketch:read",
                List.of(ToolArg.id("sketchId", "The illustration", true),
                        ToolArg.id("slideId", "The slide (default: the first)", false),
                        ToolArg.enumOf("annotate", "yes (default): also return the picture with problems boxed", "yes", "yes", "no"),
                        ToolArg.stringList("ignore", "Rule ids to skip (e.g. near-miss-alignment, near-edge)", SlideLint.RULES.size(), 40),
                        ToolArg.number("minFontPx", "Smallest readable font in px on a 960 px wide slide (default 12; scaled for other sizes)", 6, 60, false),
                        ToolArg.number("margin", "Safe margin from the edge in percent of the shorter side (default 2)", 0, 10, false)),
                (caller, a) -> lint(caller.userId(), a)).asHeavy());
    }

    private Object lint(String userId, ToolArgs a) throws Exception {
        Set<String> ignore = new LinkedHashSet<>();
        if (a.has("ignore")) {
            for (String rule : a.strings("ignore")) {
                if (!SlideLint.RULES.contains(rule)) throw new McpToolException("Unknown rule '" + McpBounds.clip(rule, 40) + "'. Rules: " + String.join(", ", SlideLint.RULES) + ".");
                ignore.add(rule);
            }
        }
        SlideLint.Options options = new SlideLint.Options(a.has("margin") ? a.number("margin") : 2.0, a.has("minFontPx") ? a.number("minFontPx") : 12.0, ignore);

        RenderMcpTools.PreparedSlide slide = renders.prepareSlide(userId, a.str("sketchId"), a.str("slideId"));
        JsonNode measured = platform.measureSlide(slide.document(), slide.slideId());
        SlideLint.Report report = SlideLint.lint(slide.layer(), measured, options);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("slideId", slide.slideId());
        out.put("title", McpBounds.clip(slide.title(), 80));
        out.put("canvas", Map.of("width", report.width(), "height", report.height()));
        out.put("objects", report.objects());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("errors", report.count(SlideLint.ERROR));
        summary.put("warnings", report.count(SlideLint.WARNING));
        summary.put("info", report.count(SlideLint.INFO));
        out.put("summary", summary);
        out.put("clean", report.count(SlideLint.ERROR) == 0);
        List<Map<String, Object>> issues = new ArrayList<>();
        Map<String, String> english = translations.bundle("en");
        Set<String> mcpFixKeys = new LinkedHashSet<>(LintConfig.get().strings("mcpFixKeys"));   // the model reads English; the editor shows the same issues translated
        int n = 0;
        for (SlideLint.Issue i : report.issues()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("n", ++n);
            m.put("rule", i.rule());
            m.put("severity", i.severity());
            m.put("nodeIds", i.nodeIds());
            m.put("message", LintMessages.message(i, english));
            if (i.region() != null) m.put("region", Map.of("x", Math.round(i.region().x()), "y", Math.round(i.region().y()), "width", Math.round(i.region().width()), "height", Math.round(i.region().height())));
            // the editor's lint button can also delete, bring to front and drop arrowheads; update_nodes can't, so those are not offered here
            if (!i.updates().isEmpty() && i.updates().stream().allMatch(u -> mcpFixKeys.containsAll(u.keySet()))) m.put("fix", Map.of("tool", "update_nodes", "updates", i.updates()));
            String advice = LintMessages.advice(i, english);
            if (advice != null) m.put("advice", advice);
            issues.add(m);
        }
        out.put("issues", issues);
        if (report.omitted() > 0) out.put("omittedIssues", report.omitted());
        if (!ignore.isEmpty()) out.put("ignoredRules", ignore);
        out.put("next", issues.isEmpty() ? "No problems found." : "Fix the errors (apply the `fix` updates where given, or follow the advice), then lint again. Fixes are suggestions: check them against the picture.");

        if (!"yes".equals(a.str("annotate"))) return out;
        double dpi = Math.max(24, Math.min(192, 96.0 * PICTURE_WIDTH / Math.max(1, report.width())));
        byte[] png = platform.renderSlide(slide.document(), slide.slideId(), dpi);
        byte[] marked = report.issues().isEmpty() ? png : LintAnnotator.annotate(png, report, report.width());
        out.put("picture", "Boxes are numbered like the issues; red = error, orange = warning, blue = info.");
        return new McpImage(marked, mapper.writeValueAsString(out));
    }
}
