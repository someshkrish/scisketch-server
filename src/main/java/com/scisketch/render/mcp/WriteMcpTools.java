package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.controller.v1.FolderController;
import com.scisketch.render.controller.v1.PublishController;
import com.scisketch.render.controller.v1.SketchController;
import com.scisketch.render.mcp.scene.SceneOps;
import com.scisketch.render.mcp.scene.SketchEditor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;
import static com.scisketch.render.mcp.McpBounds.text;
import static com.scisketch.render.mcp.McpBounds.value;

/**
 * Tools that change the user's folders, sketches, slides and shapes. Every one runs as the token's user
 * through the existing controllers (folders, rename, move, templates) or {@link SketchEditor} (scene graph),
 * so ownership/share checks and storage quotas apply exactly as in the web app. What is deliberately NOT
 * here: sharing, publishing, deleting whole sketches/folders, anything account- or organisation-related.
 */
@Component
public class WriteMcpTools implements McpToolProvider {
    private static final String ETAG_HELP = "The `etag` from your latest get_sketch_outline / list_nodes / edit result. "
            + "The edit is refused if the sketch changed since.";
    private static final String EDITOR_NOTE = "Changes are saved straight to the sketch. If the user has this sketch open in the SciSketch editor, "
            + "their next autosave can overwrite the change, so ask them to close or reload it.";

    private final ObjectMapper mapper;
    private final SketchController sketches;
    private final FolderController folders;
    private final PublishController published;
    private final SketchEditor editor;

    public WriteMcpTools(ObjectMapper mapper, SketchController sketches, FolderController folders,
            PublishController published, SketchEditor editor) {
        this.mapper = mapper;
        this.sketches = sketches;
        this.folders = folders;
        this.published = published;
        this.editor = editor;
    }

    private static final ToolArg SKETCH_ID = ToolArg.id("sketchId", "The sketch id", true);
    private static final ToolArg ETAG = ToolArg.requiredString("etag", ETAG_HELP, 32);
    private static final ToolArg SLIDE_ID = ToolArg.id("slideId", "The slide id (illustrations; default: the first slide)", false);

    @Override
    public List<McpTool> tools() {
        return List.of(
                McpTool.write("create_folder", "Create a folder",
                        "Create a new folder for organising sketches.", "sketch:write", false,
                        List.of(ToolArg.requiredString("name", "Folder name (1-120 characters)", 120)),
                        (caller, a) -> folderResult(folders.createFolder(caller.userId(), Map.of("name", a.str("name"))))),

                McpTool.write("rename_folder", "Rename a folder",
                        "Rename one of your folders.", "sketch:write", true,
                        List.of(ToolArg.id("folderId", "The folder id", true),
                                ToolArg.requiredString("name", "New name (1-120 characters)", 120)),
                        (caller, a) -> folderResult(folders.renameFolder(caller.userId(), a.str("folderId"), Map.of("name", a.str("name"))))),

                McpTool.write("create_sketch", "Create an illustration or poster",
                        "Create a new, empty illustration or poster (optionally inside a folder). A new poster is created without content: its "
                                + "layout is set up by the first add_poster_section, so build it with add_poster_section / add_poster_text / add_poster_image, "
                                + "or start from a template with create_sketch_from_template. Building a poster? Call get_poster_guide first.",
                        "sketch:write", false,
                        List.of(ToolArg.requiredEnum("kind", "illustration or poster", "illustration", "poster"),
                                ToolArg.requiredString("name", "Sketch name (1-120 characters)", 120),
                                ToolArg.id("folderId", "Put it in this folder", false)),
                        (caller, a) -> createSketch(caller.userId(), a)),

                McpTool.write("create_sketch_from_template", "Create a sketch from a template",
                        "Copy a published template (find ids with search_templates) into a new sketch the user owns. Use this to start a poster (call get_poster_guide first).",
                        "sketch:write", false,
                        List.of(ToolArg.id("templateId", "The template id from search_templates", true),
                                ToolArg.string("name", "Rename the copy (default: the template's name)", 120)),
                        (caller, a) -> {
                            JsonNode made = McpSupport.body(mapper, published.useTemplate(caller.userId(), a.str("templateId")));
                            String id = made.path("id").asText();
                            if (a.has("name")) {
                                McpSupport.body(mapper, sketches.renameSketch(caller.userId(), id, Map.of("name", a.str("name"))));
                                editor.alignDocumentName(caller.userId(), id, a.str("name"));
                            }
                            return sketchResult(made.path("id").asText(), a.has("name") ? a.str("name") : text(made, "name", 120), made.path("type"), null);
                        }),

                McpTool.write("rename_sketch", "Rename a sketch",
                        "Rename an illustration or poster you can edit.", "sketch:write", true,
                        List.of(SKETCH_ID, ToolArg.requiredString("name", "New name (1-120 characters)", 120)),
                        (caller, a) -> {
                            JsonNode r = McpSupport.body(mapper, sketches.renameSketch(caller.userId(), a.str("sketchId"), Map.of("name", a.str("name"))));
                            editor.alignDocumentName(caller.userId(), a.str("sketchId"), r.path("name").asText());
                            return sketchResult(r.path("id").asText(), text(r, "name", 120), r.path("type"), value(r, "folderId"));
                        }),

                McpTool.write("move_sketch", "Move a sketch to a folder",
                        "Move a sketch into one of your folders, or to the top level when folderId is omitted.", "sketch:write", true,
                        List.of(SKETCH_ID, ToolArg.id("folderId", "Target folder; omit to move to the top level", false)),
                        (caller, a) -> {
                            Map<String, String> body = new HashMap<>();
                            if (a.has("folderId")) body.put("folderId", a.str("folderId"));
                            JsonNode r = McpSupport.body(mapper, sketches.moveSketch(caller.userId(), a.str("sketchId"), body));
                            return sketchResult(r.path("id").asText(), text(r, "name", 120), r.path("type"), value(r, "folderId"));
                        }),

                McpTool.write("add_slide", "Add a slide to an illustration",
                        "Append a new, empty slide to an illustration (not posters). A brand-new illustration has no slides yet, so the first add_slide "
                                + "creates its first (and only) slide: call it once per slide you need, never to \"make room\" for a slide that already exists. "
                                + "add_shapes / add_image without a slideId draw on the first slide, creating it when there is none. " + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, ETAG, ToolArg.string("title", "Slide title (default 'Slide N')", 120)),
                        (caller, a) -> {
                            var r = editor.edit(caller.userId(), a.str("sketchId"), a.str("etag"), (doc, poster) -> {
                                requireIllustration(poster, "Posters have no slides");
                                boolean first = doc.path("layers").isEmpty();
                                String title = a.has("title") ? a.str("title") : "Slide " + (first ? 1 : doc.path("layers").size() + 1);
                                if (first) {
                                    // no slides yet: this call makes the first one, not a hidden Slide 1 plus a second
                                    SceneOps.bootstrapIllustration(doc);
                                    SceneOps.renameSlide(doc, doc.path("layers").path(0).path("id").asText(), title);
                                    return Map.of("slideId", doc.path("layers").path(0).path("id").asText(), "title", title);
                                }
                                return Map.of("slideId", SceneOps.addSlide(doc, title), "title", title);
                            });
                            return withEtag(r);
                        }),

                McpTool.write("rename_slide", "Rename a slide",
                        "Change an illustration slide's title. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, ETAG, ToolArg.id("slideId", "The slide id", true),
                                ToolArg.requiredString("title", "New title", 120)),
                        (caller, a) -> withEtag(editor.edit(caller.userId(), a.str("sketchId"), a.str("etag"), (doc, poster) -> {
                            requireIllustration(poster, "Posters have no slides");
                            SceneOps.renameSlide(doc, a.str("slideId"), a.str("title"));
                            return Map.of("slideId", a.str("slideId"), "title", a.str("title"));
                        }))),

                McpTool.write("add_shapes", "Add shapes, text and lines to an illustration slide",
                        "Draw on an illustration slide. Up to " + SceneOps.MAX_BATCH + " items per call, applied atomically (if one is invalid nothing is saved). "
                                + "Coordinates are slide pixels (default slide 960x672) measured from the top-left; x,y is the top-left of the shape "
                                + "(for lines/arrows, the start point). Kinds: rect, rounded_rect, circle, ellipse, triangle, diamond, star, pentagon, hexagon, "
                                + "text, line, arrow. Colours are hex like #2F8F6A. Not available for posters (their layout is managed by sections). " + EDITOR_NOTE,
                        "sketch:write", false,
                        List.of(SKETCH_ID, ETAG, SLIDE_ID,
                                ToolArg.objectList("shapes", "What to add", 1, SceneOps.MAX_BATCH, SceneOps.SHAPE_ITEM)),
                        (caller, a) -> withEtag(editor.edit(caller.userId(), a.str("sketchId"), a.str("etag"), (doc, poster) -> {
                            requireIllustration(poster, "Adding objects to posters is not supported yet");
                            SceneOps.bootstrapIllustration(doc);
                            ObjectNode graph = SceneOps.graphFor(doc, false, a.str("slideId"));
                            List<Map<String, Object>> added = new ArrayList<>();
                            for (ToolArgs shape : a.list("shapes")) {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("id", SceneOps.addShape(graph, shape));
                                m.put("kind", shape.str("kind"));
                                added.add(m);
                            }
                            return Map.of("slideId", a.has("slideId") ? a.str("slideId") : doc.path("layers").path(0).path("id").asText(),
                                    "added", added);
                        }))),

                McpTool.write("update_nodes", "Change existing objects",
                        "Change position, size, colours, text or styling of existing objects (ids from list_nodes). Up to " + SceneOps.MAX_BATCH
                                + " per call, atomic. Locked objects are refused. On posters this is the editor's whole Text panel for any text block, caption, header or the title: wording, `fontFamily` (Roboto, Inter, Outfit or Helvetica), "
                                + "`fontSize`, `fill` (text colour), `fontStyle` (normal, bold, italic, bold italic), `align` (left, center, right, justify), `verticalAlign`, `lineHeight`, "
                                + "`listStyle` (none, bullet, ordered: a real list) and `textDecoration` (underline). Backgrounds, padding, borders and picture position: style_poster_node; "
                                + "themes: style_poster; sizes of sections and blocks: resize_poster_sections / resize_poster_blocks. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, ETAG, SLIDE_ID,
                                ToolArg.objectList("updates", "The changes, one per object", 1, SceneOps.MAX_BATCH, SceneOps.UPDATE_ITEM)),
                        (caller, a) -> withEtag(editor.edit(caller.userId(), a.str("sketchId"), a.str("etag"), (doc, poster) -> {
                            ObjectNode graph = SceneOps.graphFor(doc, poster, a.str("slideId"));
                            List<String> changed = new ArrayList<>();
                            for (ToolArgs u : a.list("updates")) {
                                SceneOps.updateNode(graph, poster, u);
                                changed.add(u.str("nodeId"));
                            }
                            return Map.of("updated", changed);
                        }))),

                McpTool.write("remove_nodes", "Delete objects from an illustration slide",
                        "PERMANENTLY remove objects (and anything inside them) from an illustration slide. Cannot be undone through MCP. "
                                + "Needs the separate delete permission. Locked objects are refused. " + EDITOR_NOTE,
                        "sketch:delete", true,
                        List.of(SKETCH_ID, ETAG, SLIDE_ID,
                                ToolArg.stringList("nodeIds", "Ids of the objects to delete (max " + SceneOps.MAX_BATCH + ")", SceneOps.MAX_BATCH, 64)),
                        (caller, a) -> withEtag(editor.edit(caller.userId(), a.str("sketchId"), a.str("etag"), (doc, poster) -> {
                            if (a.strings("nodeIds") == null || a.strings("nodeIds").isEmpty()) throw new McpToolException("Give at least one node id.");
                            ObjectNode graph = SceneOps.graphFor(doc, poster, a.str("slideId"));
                            int removed = 0;
                            for (String nodeId : a.strings("nodeIds")) removed += SceneOps.removeNode(graph, poster, nodeId);
                            return Map.of("removedNodes", removed);
                        }))));
    }

    // ---- bodies ----------------------------------------------------------------------------------

    private Object createSketch(String userId, ToolArgs a) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", a.str("name"));
        body.put("type", a.str("kind").equals("poster") ? 3 : 1);
        JsonNode made = McpSupport.body(mapper, sketches.createSketch(userId, body));
        String id = made.path("id").asText();
        Object folderId = null;
        if (a.has("folderId")) {
            JsonNode moved = McpSupport.body(mapper, sketches.moveSketch(userId, id, Map.of("folderId", a.str("folderId"))));
            folderId = value(moved, "folderId");
        }
        Map<String, Object> out = sketchResult(id, text(made, "name", 120), made.path("type"), folderId);
        if (a.str("kind").equals("poster")) out.put("next", POSTER_GUIDE_HINT);
        return out;
    }

    /** Shown when a poster is created: the model has just started a poster, which is exactly when the guide matters. */
    static final String POSTER_GUIDE_HINT = "Poster created. If you have not read it yet, call get_poster_guide now (question round, layout rules, canvas size, every setting); "
            + "then set the canvas size with set_poster_canvas before adding text.";

    private Object folderResult(org.springframework.http.ResponseEntity<?> response) {
        JsonNode f = McpSupport.body(mapper, response);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("id", value(f, "id"));
        out.put("name", text(f, "name", 120));
        return out;
    }

    private static Map<String, Object> sketchResult(String id, String name, JsonNode type, Object folderId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("id", id);
        out.put("name", name);
        out.put("type", type.isNumber() ? (type.asInt() == 3 ? "poster" : type.asInt() == 1 ? "illustration" : "type-" + type.asInt()) : null);
        out.put("folderId", folderId);
        return out;
    }

    private static void requireIllustration(boolean poster, String message) {
        if (poster) throw new McpToolException(message + ".");
    }

    /** Merges the edit's own result with the new etag (which the model must quote on its next edit). */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> withEtag(SketchEditor.EditResult r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("etag", r.etag());
        out.putAll((Map<String, Object>) r.result());
        out.put("saved", true);
        return out;
    }
}
