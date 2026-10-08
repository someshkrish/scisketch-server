package com.scisketch.render.mcp;

import com.scisketch.render.mcp.scene.SceneOps;
import com.scisketch.render.mcp.scene.SketchEditor;
import com.scisketch.render.mcp.scene.SlideOps;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The slide panel and canvas settings of the illustration editor, for Claude: reorder, remove, background colour and canvas size, plus
 * duplicate (what building a deck from a template slide needs). Adding and renaming slides are {@code add_slide} / {@code rename_slide}.
 * The logic is {@link SlideOps}; each edit goes through {@link SketchEditor} (revision check, per-sketch lock, normal save), so it is
 * atomic and a stale revision is refused.
 */
@Component
public class SlideMcpTools implements McpToolProvider {
    private static final String EDITOR_NOTE = "Saved straight to the sketch; if the user has it open in the editor their next autosave can overwrite it, "
            + "so ask them to close or reload it first.";
    private static final ToolArg SKETCH_ID = ToolArg.id("sketchId", "The illustration", true);
    private static final ToolArg REVISION = ToolArg.requiredString("revision",
            "The `revision` from your latest get_sketch_outline / list_nodes / edit result.", 32);
    private static final ToolArg SLIDE = ToolArg.id("slideId", "The slide (ids from get_sketch_outline)", true);

    private final SketchEditor editor;

    public SlideMcpTools(SketchEditor editor) {
        this.editor = editor;
    }

    @Override
    public List<McpTool> tools() {
        return List.of(
                McpTool.write("move_slide", "Reorder slides",
                        "Move a slide to a new place in the deck: give `position` (its new slide number, 1 = first) OR `direction` (up, down, beginning, end), "
                                + "like the slide panel's menu. Other slides shift to make room. Returns the new order. get_sketch_outline shows each slide's position. " + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, REVISION, SLIDE,
                                ToolArg.optionalInteger("position", "New slide number, 1-" + SceneOps.MAX_SLIDES, 1, SceneOps.MAX_SLIDES),
                                ToolArg.enumOf("direction", "Or move one step or to an end", null, SlideOps.DIRECTIONS.toArray(new String[0]))),
                        (userId, a) -> edit(userId, a, doc -> {
                            int at = SlideOps.move(doc, a.str("slideId"), a.integer("position"), a.str("direction"));
                            return result(doc, "movedTo", at);
                        })),

                McpTool.write("duplicate_slide", "Duplicate a slide",
                        "Copy a slide with everything on it (new object ids) and put the copy right after the original, or at `position`. Use it to repeat a "
                                + "layout (a template slide with the title, footer and accents) instead of redrawing it, then change the copy. Not a button in the "
                                + "editor. Up to " + SceneOps.MAX_SLIDES + " slides. " + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, REVISION, SLIDE,
                                ToolArg.string("title", "Title of the copy (default: the original's title + \" (copy)\")", 120),
                                ToolArg.optionalInteger("position", "Slide number for the copy (default: right after the original)", 1, SceneOps.MAX_SLIDES)),
                        (userId, a) -> edit(userId, a, doc -> {
                            String id = SlideOps.duplicate(doc, a.str("slideId"), a.has("title") ? a.str("title") : null, a.integer("position"));
                            return result(doc, "newSlideId", id);
                        })),

                McpTool.write("set_slide_background", "Set a slide's background colour",
                        "Change the background colour of one slide, or of every slide with `all`: yes (the slide panel's Background Colour). The colour also becomes "
                                + "the default for slides added later. Colours are hex like #FFF8EC. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, REVISION,
                                ToolArg.id("slideId", "The slide (required unless all=yes)", false),
                                ToolArg.color("colour", "The background colour"),
                                ToolArg.enumOf("all", "yes: apply to every slide (default no)", "no", "yes", "no")),
                        (userId, a) -> edit(userId, a, doc -> {
                            if (!a.has("colour")) throw new McpToolException("Give the `colour`.");
                            boolean all = "yes".equals(a.str("all"));
                            if (!all && !a.has("slideId")) throw new McpToolException("Give a `slideId`, or all=yes for every slide.");
                            int n = SlideOps.setBackground(doc, a.has("slideId") ? a.str("slideId") : null, a.str("colour"), all);
                            return result(doc, "slidesChanged", n);
                        })),

                McpTool.write("set_slide_size", "Set the canvas size",
                        "Resize the canvas, with every setting of the editor's canvas bar: a `preset` (" + String.join(", ", SlideOps.PRESETS.keySet())
                                + "; Default is the Reset button, 960x672), OR `width` and `height` in a `unit` (px, in, cm; 96 px per inch), OR an `aspectRatio` ("
                                + String.join(", ", SlideOps.ASPECTS.keySet()) + ") with one side (or none: the current width is kept and the height follows). "
                                + "`applyTo` all (default, the bar's Apply to All Slides) or slide (only `slideId`, which then keeps its own size). Existing objects "
                                + "are not scaled; `keepContent` says which point of the old canvas they stay attached to (top-left: nothing moves, the canvas grows "
                                + "right and down; center; bottom-right: content moves by the whole change, as when dragging the top-left handle). Objects that no "
                                + "longer fit are not deleted, they lie outside the canvas: check with render_slide. Set the size BEFORE drawing. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, REVISION,
                                ToolArg.number("width", "Width in `unit`", 0.1, 100_000, false),
                                ToolArg.number("height", "Height in `unit`", 0.1, 100_000, false),
                                ToolArg.enumOf("unit", "Unit of width/height (default px)", "px", SlideOps.UNITS.toArray(new String[0])),
                                ToolArg.enumOf("aspectRatio", "A ratio preset; the other side follows", null, SlideOps.ASPECTS.keySet().toArray(new String[0])),
                                ToolArg.enumOf("preset", "Or a named size", null, SlideOps.PRESETS.keySet().toArray(new String[0])),
                                ToolArg.enumOf("applyTo", "all slides (default) or just `slideId`", "all", "all", "slide"),
                                ToolArg.id("slideId", "The slide, when applyTo=slide", false),
                                ToolArg.enumOf("keepContent", "Which point of the old canvas the content stays attached to (default top-left)", "top-left", SlideOps.KEEP.toArray(new String[0]))),
                        (userId, a) -> edit(userId, a, doc -> {
                            boolean one = "slide".equals(a.str("applyTo"));
                            if (one && !a.has("slideId")) throw new McpToolException("applyTo=slide needs a `slideId`.");
                            if (!one && a.has("slideId")) throw new McpToolException("A `slideId` only makes sense with applyTo=slide.");
                            int current = one ? (int) doc.path("layers").path(SlideOps.indexOf(doc, a.str("slideId"))).path("width").asDouble(doc.path("width").asDouble(960))
                                    : (int) doc.path("width").asDouble(960);
                            SlideOps.Size size = SlideOps.resolveSize(a.number("width"), a.number("height"), a.str("unit"), a.str("aspectRatio"), a.str("preset"), current);
                            SlideOps.resize(doc, one ? a.str("slideId") : null, size.width(), size.height(), a.str("keepContent"));
                            Map<String, Object> m = result(doc, "width", size.width());
                            m.put("height", size.height());
                            m.put("appliedTo", one ? "slide " + a.str("slideId") : "all slides");
                            return m;
                        })),

                McpTool.write("remove_slide", "Remove a slide",
                        "PERMANENTLY remove a slide and everything on it (the slide panel's Remove Slide). The last remaining slide can't be removed. `confirmTitle` must be "
                                + "the slide's exact current title, so you can't remove the wrong one. Needs the separate delete permission. " + EDITOR_NOTE,
                        "sketch:delete", true,
                        List.of(SKETCH_ID, REVISION, SLIDE, ToolArg.requiredString("confirmTitle", "The slide's exact title, to confirm", 120)),
                        (userId, a) -> edit(userId, a, doc -> {
                            String title = SlideOps.remove(doc, a.str("slideId"), a.str("confirmTitle"));
                            return result(doc, "removedTitle", title);
                        })));
    }

    @FunctionalInterface
    private interface SlideEdit {
        Map<String, Object> apply(com.fasterxml.jackson.databind.node.ObjectNode doc);
    }

    private Object edit(String userId, ToolArgs a, SlideEdit edit) {
        SketchEditor.EditResult r = editor.edit(userId, a.str("sketchId"), a.str("revision"), (doc, poster) -> {
            if (poster) throw new McpToolException("Posters have no slides; their layout is sections (see add_poster_section).");
            return edit.apply(doc);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("revision", r.revision());
        @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) r.result();
        out.putAll(m);
        out.put("saved", true);
        return out;
    }

    private static Map<String, Object> result(com.fasterxml.jackson.databind.node.ObjectNode doc, String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(key, value);
        m.put("slides", SlideOps.overview(doc));
        return m;
    }
}
