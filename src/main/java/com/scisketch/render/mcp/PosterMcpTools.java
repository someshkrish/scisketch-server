package com.scisketch.render.mcp;

import com.scisketch.render.mcp.scene.PosterOps;
import com.scisketch.render.mcp.scene.SceneOps;
import com.scisketch.render.mcp.scene.SketchEditor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Poster layout tools: add and remove sections, and add text inside them. The grid maths is the poster editor's own
 * {@code PosterLayoutService}; the edit goes through {@link SketchEditor} (etag check, per-sketch lock, saved via the
 * normal scene-graph save). Existing text (headers, body text) is changed with {@code update_nodes}.
 */
@Component
public class PosterMcpTools implements McpToolProvider {
    private static final String EDITOR_NOTE = "Saved straight to the poster; if the user has it open in the editor their next autosave can overwrite it, "
            + "so ask them to close or reload it first.";
    private static final ToolArg SKETCH_ID = ToolArg.id("sketchId", "The poster", true);
    private static final ToolArg ETAG = ToolArg.requiredString("etag",
            "The `etag` from your latest get_sketch_outline / list_nodes / edit result.", 32);

    private final SketchEditor editor;
    private final PosterOps posters;

    public PosterMcpTools(SketchEditor editor, PosterOps posters) {
        this.editor = editor;
        this.posters = posters;
    }

    @Override
    public List<McpTool> tools() {
        return List.of(
                McpTool.write("add_poster_section", "Add a section to a poster",
                        "Add a section (a titled panel) or the title banner to a poster. By default the new section is a full-width band added at the "
                                + "`placement` edge (bottom = below everything, right = a full-height column on the right, ...). With `nextTo` (the id of an "
                                + "existing section from list_nodes) that section is split in half and the new one takes the `placement` half. The title "
                                + "banner always goes on top and a poster has only one. Works on a brand-new blank poster. Set the header text with `header`; "
                                + "fill the section with add_poster_text. " + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, ETAG,
                                ToolArg.enumOf("kind", "section (default) or the title banner", "section", "section", "title"),
                                ToolArg.string("header", "The section's header text (default HEADER); ignored for the title banner", 120),
                                ToolArg.enumOf("placement", "Where the new section goes", "bottom", "bottom", "right", "top", "left"),
                                ToolArg.id("nextTo", "Split this existing section instead of adding a band at the canvas edge", false)),
                        (caller, a) -> run(caller.userId(), a, (doc) -> {
                            String header = a.has("header") ? a.str("header") : null;
                            return posters.addSection(doc, a.str("kind"), header, a.str("placement"), a.has("nextTo") ? a.str("nextTo") : null);
                        })),

                McpTool.write("add_poster_text", "Add a text block to a poster section",
                        "Add a paragraph (or a caption) at the bottom of a poster section's content area. The block takes its share of the section "
                                + "automatically. Up to " + PosterOps.MAX_CONTENT_PER_SECTION + " blocks per section. Change a block's wording later with "
                                + "update_nodes. Default sizes (30 px text, 24 px caption) are the editor's and look small on the 4608 px wide poster: check " +
                                "with render_poster and raise fontSize with update_nodes. " + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, ETAG,
                                ToolArg.id("sectionId", "The section (or title banner) to add to, from list_nodes", true),
                                ToolArg.requiredText("text", "The text, up to 4000 characters", 4000),
                                ToolArg.enumOf("kind", "text (default) or caption", "text", "text", "caption")),
                        (caller, a) -> run(caller.userId(), a, (doc) -> posters.addText(doc, a.str("sectionId"), a.str("kind"), a.str("text")))),

                McpTool.write("style_poster", "Change a poster's theme, colours and spacing",
                        "Restyle the whole poster in one call, like the editor's Poster settings: a colour `theme` (" + String.join(", ", PosterOps.THEME_NAMES)
                                + "), the canvas `backgroundColor`, section panel / header bar / title banner colours, spacing (`sectionGap`, `contentMargin`, "
                                + "`headerHeight`, in inches) and the background and padding behind every text block (`textBackground`, `textPadding`). The theme is applied "
                                + "first, then your other fields override parts of it. Check the result with render_poster; change single nodes with style_poster_node. " + EDITOR_NOTE,
                        "sketch:write", true,
                        withArgs(List.of(SKETCH_ID, ETAG), PosterOps.POSTER_STYLE_ARGS),
                        (caller, a) -> run(caller.userId(), a, (doc) -> posters.stylePoster(doc, a))),

                McpTool.write("style_poster_node", "Change the background or padding of poster nodes",
                        "Style individual poster nodes (up to " + SceneOps.MAX_BATCH + " per call, atomic), every setting the editor's side panel has: `background` of a section, title banner, header bar, "
                                + "text/caption block or image frame; a section's `headerColor`, `headerTextColor`, `headerHeight`, `contentMargin` and own `sectionGap`; the inner `padding` of text, "
                                + "caption and header blocks (inches, all sides or one side each); BORDERS of sections and the title banner (`borderColor`, `borderWidth`, `borderEdges`, "
                                + "`borderInsets`) and of a section's header bar (`headerBorder*`); an image frame's `fit`, and its picture's zoom and position inside the frame "
                                + "(`imageScale`, `imageOffsetX`, `imageOffsetY`). Text wording and font styling (size, font, colour, bold, italic, underline, alignment, line spacing, "
                                + "lists) are changed with update_nodes; sizes of sections and blocks with resize_poster_sections / resize_poster_blocks. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, ETAG, ToolArg.objectList("nodes", "The nodes to style, one entry each", 1, SceneOps.MAX_BATCH, PosterOps.NODE_STYLE_ITEM)),
                        (caller, a) -> run(caller.userId(), a, (doc) -> {
                            List<String> styled = new java.util.ArrayList<>();
                            for (ToolArgs item : a.list("nodes")) styled.add(posters.styleNode(doc, item));
                            return Map.of("styled", styled);
                        })),

                McpTool.write("remove_poster_node", "Remove anything from a poster (the editor's Delete button)",
                        "PERMANENTLY remove any one element, like the Delete button in the editor's side panel: a whole section (with its header and everything in it), "
                                + "the title banner, a section's header (the colour bar disappears and the content fills the space; add_poster_header brings it back), "
                                + "a text block, a caption, or a picture (a caption attached to that picture goes with it). The layout closes up around the gap. "
                                + "Needs the separate delete permission. " + EDITOR_NOTE,
                        "sketch:delete", true,
                        List.of(SKETCH_ID, ETAG, ToolArg.id("nodeId", "The section, title banner, header, text block, caption or picture to remove, from list_nodes", true)),
                        (caller, a) -> run(caller.userId(), a, (doc) -> posters.removeNode(doc, a.str("nodeId")))),

                McpTool.write("add_poster_header", "Give a section a header bar again",
                        "Put a header bar (and its text) back on a section whose header was removed with remove_poster_node. A section normally comes with one. "
                                + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, ETAG, ToolArg.id("sectionId", "The section to give a header to, from list_nodes", true),
                                ToolArg.string("header", "The header text (default HEADER)", 120)),
                        (caller, a) -> run(caller.userId(), a, (doc) -> posters.addHeader(doc, a.str("sectionId"), a.has("header") ? a.str("header") : null))),

                McpTool.write("attach_poster_caption", "Attach a caption to a picture",
                        "The editor's \"Add caption\" on a picture: the picture's own frame is split in half and the lower half becomes a caption tied to that picture "
                                + "(it moves and is deleted with it). Unlike add_poster_text kind=caption, which takes an equal share of the section's height, this only "
                                + "shares the picture's own space. Each picture can have one. Restyle it with update_nodes. " + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, ETAG, ToolArg.id("imageId", "The picture frame, from list_nodes", true),
                                ToolArg.text("text", "The caption text, up to 4000 characters", 4000)),
                        (caller, a) -> run(caller.userId(), a, (doc) -> posters.attachCaption(doc, a.str("imageId"), a.has("text") ? a.str("text") : ""))),

                McpTool.write("set_poster_canvas", "Set the poster's size, preset and canvas colour",
                        "The canvas bar under the editor. Give a `preset` (" + String.join(", ", PosterOps.CANVAS_PRESET_IDS) + "; the editor's Presets menu: portrait "
                                + "24x36 in, 36x48 in, A0 841x1189 mm, A1 594x841 mm; landscape 48x36 in (default), 56x36, 60x36, A0 1189x841 mm; other 20x30, 30x40, 42x60 in, "
                                + "B0 1000x1414 mm, B1 707x1000 mm), OR a `width` and/or `height` in `unit` (in default, cm, mm, px; 96 px = 1 in), optionally with an `aspect` "
                                + "(16:9, 10:7, 4:3, 1:1, 2:3; with only `width` the height follows, with only `height` the width follows). Each side must be 90-20000 px. "
                                + "`backgroundColor` sets the canvas colour. Sections keep their proportions, but font sizes, padding and gaps are in pixels and do NOT scale: "
                                + "set the size BEFORE styling text, and re-check with render_poster. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, ETAG,
                                ToolArg.enumOf("preset", "A size from the editor's Presets menu", null, PosterOps.CANVAS_PRESET_IDS.toArray(new String[0])),
                                ToolArg.number("width", "Custom width in `unit`", 0.01, 100000, false),
                                ToolArg.number("height", "Custom height in `unit`", 0.01, 100000, false),
                                ToolArg.enumOf("unit", "Unit for width/height (default in)", null, PosterOps.CANVAS_UNITS.toArray(new String[0])),
                                ToolArg.enumOf("aspect", "Aspect ratio (width : height) to apply", null, PosterOps.ASPECT_IDS.toArray(new String[0])),
                                ToolArg.color("backgroundColor", "Canvas colour")),
                        (caller, a) -> run(caller.userId(), a, (doc) -> posters.setCanvas(doc, a))),

                McpTool.write("resize_poster_sections", "Drag a divider between poster sections",
                        "Change how much of the poster a section takes by moving one of its edges, like dragging a resize handle in the editor. `edge` is the side of "
                                + "`sectionId` that moves (it must face another section, not the poster border); the sections across that divider give or take the space, and "
                                + "everything stays tiled. Give EITHER `toPct` (make the section this % of the poster's width, for left/right edges, or height, for top/bottom) "
                                + "OR `deltaPct` (grow it by this % of the poster; negative shrinks). It stops early if a neighbour would drop under 80 px wide / 60 px high. "
                                + "list_nodes and the result show every section's widthPct / heightPct. Use this to make a footer thin, a figure column wide, a title banner "
                                + "taller. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, ETAG, ToolArg.id("sectionId", "The section (or title banner) whose edge moves, from list_nodes", true),
                                ToolArg.requiredEnum("edge", "Which edge of that section moves", "left", "right", "top", "bottom"),
                                ToolArg.number("toPct", "Make the section this % of the poster's width/height, 3-95", 3, 95, false),
                                ToolArg.number("deltaPct", "Grow the section by this % of the poster's width/height (negative shrinks), -90 to 90", -90, 90, false)),
                        (caller, a) -> run(caller.userId(), a, (doc) -> {
                            if (a.has("toPct") == a.has("deltaPct")) throw new McpToolException("Give exactly one of toPct or deltaPct.");
                            return posters.resizeSections(doc, a.str("sectionId"), a.str("edge"), a.has("toPct") ? a.number("toPct") : null,
                                    a.has("deltaPct") ? a.number("deltaPct") : null);
                        })),

                McpTool.write("resize_poster_blocks", "Change how a section's height is shared between its blocks",
                        "Blocks added to a section share its height EQUALLY whatever they hold (a one-line text block gets as much room as a figure). Give every block of "
                                + "the section a relative `weight` to change that: weights 1, 3 give a quarter and three quarters; 1, 1, 1 restores equal thirds. Each block needs "
                                + "at least 4%. Works on sections whose blocks form a simple top-to-bottom stack (the usual case). Block ids come from list_nodes. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, ETAG, ToolArg.id("sectionId", "The section (or title banner)", true),
                                ToolArg.objectList("blocks", "One entry for EVERY block in the section", 1, PosterOps.MAX_CONTENT_PER_SECTION,
                                        List.of(ToolArg.id("nodeId", "The block (text, caption or picture frame)", true),
                                                ToolArg.number("weight", "Relative share of the section's height, 0.1-100", 0.1, 100, true)))),
                        (caller, a) -> run(caller.userId(), a, (doc) -> posters.resizeBlocks(doc, a.str("sectionId"), a.list("blocks")))));
    }

    private static List<ToolArg> withArgs(List<ToolArg> first, List<ToolArg> more) {
        List<ToolArg> all = new java.util.ArrayList<>(first);
        all.addAll(more);
        return all;
    }

    private interface PosterEdit {
        Map<String, Object> apply(com.fasterxml.jackson.databind.node.ObjectNode doc);
    }

    private Object run(String userId, ToolArgs a, PosterEdit edit) {
        SketchEditor.EditResult r = editor.edit(userId, a.str("sketchId"), a.str("etag"), (doc, poster) -> {
            if (!poster) throw new McpToolException("This tool only works on posters; use add_shapes / update_nodes for illustrations.");
            posters.bootstrap(doc);
            return edit.apply(doc);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("etag", r.etag());
        @SuppressWarnings("unchecked") Map<String, Object> result = (Map<String, Object>) r.result();
        out.putAll(result);
        out.put("saved", true);
        return out;
    }
}
