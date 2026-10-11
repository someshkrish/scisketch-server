package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.scene.SketchEditor;
import com.scisketch.render.modal.RevisionSource;
import com.scisketch.render.modal.SketchRevision;
import com.scisketch.render.service.RevisionCompareService;
import com.scisketch.render.service.RevisionException;
import com.scisketch.render.service.RevisionService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Revisions through MCP: named snapshots of an illustration that belong to the token's user (the same list the
 * person sees in the editor's History panel, private to them). The logic is {@link RevisionService}; restore goes
 * through {@link SketchEditor} like every other change to a sketch's content. Marking a revision FINAL (what
 * viewers and publishing use) is deliberately not available here: it changes what other people see.
 */
@Component
public class RevisionMcpTools implements McpToolProvider {
    private static final String EDITOR_NOTE = "Saved straight to the sketch; if the user has it open in the editor their next autosave can overwrite it, "
            + "so ask them to close or reload it first.";
    private static final ToolArg SKETCH_ID = ToolArg.id("sketchId", "The illustration", true);
    private static final ToolArg ETAG = ToolArg.requiredString("etag",
            "The `etag` from your latest get_sketch_outline / list_nodes / edit result.", 32);
    private static final ToolArg REVISION_ID = ToolArg.id("revisionId", "The revision (ids from list_revisions)", true);
    private static final ToolArg REVISION_ID_OR_CURRENT = ToolArg.requiredString("revisionId",
            "The revision (ids from list_revisions), or `current` for the illustration as it is now", 64);

    private final RevisionService revisions;
    private final RevisionCompareService compare;
    private final SketchEditor editor;
    private final ObjectMapper mapper;

    public RevisionMcpTools(RevisionService revisions, RevisionCompareService compare, SketchEditor editor, ObjectMapper mapper) {
        this.revisions = revisions;
        this.compare = compare;
        this.editor = editor;
        this.mapper = mapper;
    }

    @Override
    public List<McpTool> tools() {
        return List.of(
                McpTool.write("create_revision", "Save a revision",
                        "Save the illustration exactly as it is now (every slide) as a named revision you or the user can come back to. Do this before a large "
                                + "rewrite or restyle, and when a milestone is reached. Revisions belong to the user, count toward their storage, and at most "
                                + RevisionService.MAX_PER_SKETCH + " are kept per sketch (delete_revision frees room). A new revision records the one the working copy "
                                + "was based on, so it carries the history of the ones before it.",
                        "sketch:write", false,
                        List.of(SKETCH_ID, ToolArg.requiredString("name", "A short name, e.g. 'Before restyle' (max " + RevisionService.MAX_NAME_LENGTH + " characters)",
                                RevisionService.MAX_NAME_LENGTH)),
                        (caller, a) -> dto(run(() -> revisions.create(caller.userId(), a.str("sketchId"), a.str("name"),
                                RevisionSource.MCP, caller.tokenName())))),

                McpTool.readOnly("list_revisions", "List revisions",
                        "List the saved revisions of an illustration, newest first (the first is the latest; to build on one, restore_revision it): id, name, parentId (the revision it was based on), when, who saved it "
                                + "(a person or an API key), slide count, size. `baseRevisionId` is the revision the working copy derives from and `currentRevisionId` the revision identical to the content right now (null: the current content is not saved as a revision). "
                                + McpBounds.NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(SKETCH_ID),
                        (caller, a) -> {
                            RevisionService.Listing listing = run(() -> revisions.list(caller.userId(), a.str("sketchId")));
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("revisions", listing.revisions().stream().map(RevisionMcpTools::dto).toList());
                            out.put("baseRevisionId", listing.baseRevisionId());
                            out.put("currentRevisionId", listing.currentRevisionId());
                            out.put("count", listing.revisions().size());
                            out.put("limit", listing.cap());
                            return out;
                        }),

                McpTool.readOnly("compare_revisions", "Compare two revisions",
                        "Compare two saved versions of an illustration and get the difference as a unified diff (a .diff file, like `git diff`): for every "
                                + "slide, each object that was added, removed or changed, with the properties that changed. `revisionA` is the earlier side "
                                + "(default: the revision `revisionB` was based on) and `revisionB` the later side; either can be a revision id from list_revisions or "
                                + "`current` for the illustration as it is now. Pass `slideId` to compare one slide. The diff is returned as an attached file; "
                                + "use `format: text` if your client does not show attachments. " + McpBounds.NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(SKETCH_ID,
                                ToolArg.string("revisionB", "The later side: a revision id or `current`", 64),
                                ToolArg.string("revisionA", "The earlier side: a revision id or `current` (default: what revisionB was based on)", 64),
                                ToolArg.id("slideId", "Compare only this slide (ids from get_sketch_outline)", false),
                                ToolArg.enumOf("format", "file = an attached .diff file (default); text = the diff as plain text", "file", "file", "text")),
                        (caller, a) -> {
                            RevisionCompareService.Comparison c = run(() -> compare.compare(caller.userId(), a.str("sketchId"),
                                    a.has("revisionA") ? ref(a.str("revisionA")) : null, ref(a.has("revisionB") ? a.str("revisionB") : "current"),
                                    a.has("slideId") ? a.str("slideId") : null));
                            String summary = c.identical()
                                    ? "No differences between \"" + McpBounds.clip(c.aLabel(), 80) + "\" and \"" + McpBounds.clip(c.bLabel(), 80) + "\"."
                                    : "Diff of \"" + McpBounds.clip(c.aLabel(), 80) + "\" (before) against \"" + McpBounds.clip(c.bLabel(), 80)
                                            + "\" (after): " + c.added() + " lines added, " + c.removed() + " removed" + (c.truncated() ? " (truncated)" : "")
                                            + ". `node <id> <type>` lines name the object; a `slide` header names the slide. " + McpBounds.NOTE_UNTRUSTED;
                            return new McpFile(c.uri(), "text/x-diff", c.diff(), summary, "text".equals(a.str("format")));
                        }).asHeavy(),

                McpTool.readOnly("render_revision", "See a revision",
                        "Draw one slide of a saved revision (or of `current`) and return the picture, to look at what an earlier version looked like or to "
                                + "check before restoring it. Same drawing as render_slide. " + McpBounds.NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(SKETCH_ID, REVISION_ID_OR_CURRENT,
                                ToolArg.id("slideId", "The slide (default: the first; ids from get_sketch_outline)", false),
                                ToolArg.integer("dpi", "Resolution: 48-192 (96 = the slide's own pixel size)", 48, 192, 96)),
                        (caller, a) -> {
                            RevisionCompareService.RenderedSlide r = run(() -> compare.render(caller.userId(), a.str("sketchId"), ref(a.str("revisionId")),
                                    a.has("slideId") ? a.str("slideId") : null, null, a.integer("dpi")));
                            return new McpImage(r.png(), "Slide \"" + McpBounds.clip(r.slideTitle(), 80) + "\" (" + (r.slideIndex() + 1) + " of " + r.slideCount()
                                    + ") of revision \"" + McpBounds.clip(r.label(), 80) + "\" at " + a.integer("dpi") + " dpi (96 = native size).");
                        }).asHeavy(),

                McpTool.write("restore_revision", "Restore a revision",
                        "Replace the illustration's content (all slides) with a saved revision, so you can build on it. Nothing is saved automatically: if the current "
                                + "content is not saved as a revision (get_sketch_outline `revisions.currentSavedAs` is null) this refuses, because the restore would lose it; "
                                + "call create_revision first, or pass `discardCurrent: yes` only when the user said the current content can go. "
                                + "The restored revision becomes the base of the next one you save, so the history shows what you built on. Returns the new etag. " + EDITOR_NOTE,
                        "sketch:write", true,
                        List.of(SKETCH_ID, ETAG, REVISION_ID,
                                ToolArg.enumOf("discardCurrent", "yes: replace the current content even though no revision holds it (default no)", "no", "no", "yes")),
                        (caller, a) -> restore(caller, a)),

                McpTool.write("delete_revision", "Delete a revision",
                        "Permanently delete one saved revision (its snapshot is removed and its storage freed). Revisions saved from it keep their history. "
                                + "The final revision can't be deleted. Only the user's own revisions can be deleted. This cannot be undone.",
                        "sketch:delete", true,
                        List.of(SKETCH_ID, REVISION_ID,
                                ToolArg.requiredString("confirmName", "The revision's exact current name, to confirm", RevisionService.MAX_NAME_LENGTH)),
                        (caller, a) -> {
                            SketchRevision revision = run(() -> revisions.get(caller.userId(), a.str("sketchId"), a.str("revisionId")));
                            if (!revision.getName().equals(a.str("confirmName"))) {
                                throw new McpToolException("The name doesn't match this revision, so nothing was deleted.");
                            }
                            run(() -> {
                                revisions.delete(caller.userId(), a.str("sketchId"), a.str("revisionId"));
                                return null;
                            });
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("deleted", true);
                            out.put("revisionId", revision.getId());
                            out.put("name", McpBounds.clip(revision.getName(), RevisionService.MAX_NAME_LENGTH));
                            return out;
                        }));
    }

    private Object restore(McpCaller caller, ToolArgs a) {
        String userId = caller.userId();
        String sketchId = a.str("sketchId");
        String revisionId = a.str("revisionId");

        SketchRevision target = run(() -> revisions.get(userId, sketchId, revisionId));
        ObjectNode restored = parse(run(() -> revisions.snapshot(userId, sketchId, revisionId)));
        SketchEditor.Snapshot current = editor.requireEditable(userId, sketchId, a.str("etag"));
        if (!"yes".equals(a.str("discardCurrent")) && run(() -> revisions.savedStatus(userId, sketchId)).currentSavedAs() == null) {
            throw new McpToolException("The current content is not saved as a revision, so restoring would lose it. Call create_revision first "
                    + "(or pass discardCurrent: yes if the user said it can go).");
        }

        SketchEditor.EditResult r = editor.edit(userId, sketchId, a.str("etag"), (doc, poster) -> {
            // The editor names a sketch from the document and re-sends it on autosave; keep today's name, not the snapshot's.
            String currentName = doc.path("name").asText("");
            doc.removeAll();
            doc.setAll(restored);
            if (!currentName.isBlank()) doc.put("name", currentName);
            return Map.of("slides", restored.path("layers").size());
        });
        run(() -> {
            revisions.setBase(userId, sketchId, revisionId);
            return null;
        });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("etag", r.etag());
        out.put("restored", dto(target));
        out.put("saved", true);
        return out;
    }

    /** A revision reference: a revision id, or the word `current`. Anything else is not an id. */
    private static String ref(String value) {
        if (RevisionCompareService.CURRENT.equals(value) || value.matches("^[A-Za-z0-9_-]{1,64}$")) return value;
        throw new McpToolException("That is not a revision id. Use an id from list_revisions, or `current`.");
    }

    private ObjectNode parse(byte[] bytes) {
        try {
            JsonNode node = mapper.readTree(bytes);
            if (node instanceof ObjectNode o) return o;
        } catch (IOException e) {
            // falls through
        }
        throw new McpToolException("That revision's saved content could not be read.");
    }

    /** Runs a revision operation, turning its user-facing failures into tool errors the model can act on. */
    private static <T> T run(Supplier<T> call) {
        try {
            return call.get();
        } catch (RevisionException e) {
            throw new McpToolException(e.userMessage());
        }
    }

    private static Map<String, Object> dto(SketchRevision r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.getId());
        out.put("name", McpBounds.clip(r.getName(), RevisionService.MAX_NAME_LENGTH));
        out.put("parentId", r.getParentId());
        out.put("createdAt", r.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toString());
        out.put("source", r.getSource().name());
        if (r.getSourceLabel() != null) out.put("savedBy", McpBounds.clip(r.getSourceLabel(), 120));
        out.put("slideCount", r.getSlideCount());
        out.put("sizeKb", Math.round(r.getFile().getSizeMb() * 1024));
        out.put("isFinal", r.isFinal());
        return out;
    }
}
