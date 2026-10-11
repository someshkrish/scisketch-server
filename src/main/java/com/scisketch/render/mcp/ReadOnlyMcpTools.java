package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.controller.v1.AuthController;
import com.scisketch.render.controller.v1.DatasetController;
import com.scisketch.render.controller.v1.EntitlementController;
import com.scisketch.render.controller.v1.ExportController;
import com.scisketch.render.controller.v1.FolderController;
import com.scisketch.render.controller.v1.GraphController;
import com.scisketch.render.controller.v1.PublishController;
import com.scisketch.render.controller.v1.SketchController;
import com.scisketch.render.controller.v1.StorageController;
import com.scisketch.render.mcp.scene.PosterOps;
import com.scisketch.render.mcp.scene.SceneOps;
import com.scisketch.render.mcp.scene.SketchEditor;
import org.springframework.http.ResponseEntity;
import com.scisketch.render.service.RevisionService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;
import static com.scisketch.render.mcp.McpBounds.bounded;
import static com.scisketch.render.mcp.McpBounds.cap;
import static com.scisketch.render.mcp.McpBounds.clip;
import static com.scisketch.render.mcp.McpBounds.content;
import static com.scisketch.render.mcp.McpBounds.omitted;
import static com.scisketch.render.mcp.McpBounds.text;
import static com.scisketch.render.mcp.McpBounds.value;

/**
 * The read-only tools. Each one calls the existing controller method for the same data, so the
 * resource-level checks ({@code AccessControlService}: owner / shares / folder inheritance) and the
 * DTOs are exactly what the web app gets -- nothing is re-implemented, nothing can be bypassed. The
 * results are then reduced to a whitelist of bounded fields (see {@link McpBounds}).
 */
@Component
public class ReadOnlyMcpTools implements McpToolProvider {
    private final ObjectMapper mapper;
    private final AuthController auth;
    private final EntitlementController entitlements;
    private final StorageController storage;
    private final SketchController sketches;
    private final FolderController folders;
    private final DatasetController datasets;
    private final GraphController graphs;
    private final PublishController published;
    private final ExportController exports;
    private final SketchEditor editor;
    private final RevisionService revisions;
    private final PosterOps posterOps;

    public ReadOnlyMcpTools(ObjectMapper mapper, AuthController auth, EntitlementController entitlements,
            StorageController storage, SketchController sketches, FolderController folders,
            DatasetController datasets, GraphController graphs, PublishController published,
            ExportController exports, SketchEditor editor, PosterOps posterOps, RevisionService revisions) {
        this.mapper = mapper;
        this.auth = auth;
        this.entitlements = entitlements;
        this.storage = storage;
        this.sketches = sketches;
        this.folders = folders;
        this.datasets = datasets;
        this.graphs = graphs;
        this.published = published;
        this.exports = exports;
        this.editor = editor;
        this.revisions = revisions;
        this.posterOps = posterOps;
    }

    private static Map<String, Object> revisionRef(com.scisketch.render.modal.SketchRevision r) {
        if (r == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("name", McpBounds.clip(r.getName(), RevisionService.MAX_NAME_LENGTH));
        m.put("createdAt", r.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toString());
        return m;
    }

    private static final ToolArg PAGE = ToolArg.integer("page", "0-based page number", 0, 1000, 0);
    private static final ToolArg SIZE = ToolArg.integer("size", "Items per page (max 25)", 1, 25, 10);

    @Override
    public List<McpTool> tools() {
        return List.of(
                McpTool.readOnly("whoami", "Who am I / plan limits",
                        "Show the SciSketch account this connection acts as, its plan entitlements and storage usage. Call this first to confirm the connection works.",
                        "profile:read", List.of(), (caller, a) -> whoami(caller.userId())),

                McpTool.readOnly("list_sketches", "List illustrations and posters",
                        "List the user's illustrations and posters (newest first). " + NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(ToolArg.string("search", "Filter by name", 100),
                                ToolArg.id("folderId", "Only sketches in this folder", false),
                                ToolArg.enumOf("sortBy", "Sort field", "updatedAt", "updatedAt", "createdAt", "name"),
                                PAGE, SIZE),
                        (caller, a) -> listSketches(caller.userId(), a)),

                McpTool.readOnly("list_shared_sketches", "List sketches shared with me",
                        "List illustrations and posters other people shared with the user (directly, via an org, or via a folder). " + NOTE_UNTRUSTED,
                        "sketch:read", List.of(PAGE, SIZE),
                        (caller, a) -> {
                            JsonNode res = body(sketches.listSharedWithMe(caller.userId(), a.integer("page"), a.integer("size"), null));
                            return Map.of("note", NOTE_UNTRUSTED,
                                    "sketches", cap(content(res), a.integer("size")).stream().map(this::shapeSketch).toList(),
                                    "page", a.integer("page"));
                        }),

                McpTool.readOnly("list_folders", "List folders",
                        "List the user's folders (use a folder id with list_sketches). " + NOTE_UNTRUSTED,
                        "sketch:read", List.of(),
                        (caller, a) -> {
                            List<JsonNode> all = content(body(folders.listFolders(caller.userId())));
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("note", NOTE_UNTRUSTED);
                            out.put("folders", cap(all, 100).stream().map(f -> {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("id", value(f, "id"));
                                m.put("name", text(f, "name", 120));
                                m.put("parentId", value(f, "parentId"));
                                return m;
                            }).toList());
                            out.put("omitted", omitted(all.size(), 100));
                            return out;
                        }),

                McpTool.readOnly("get_sketch", "Get a sketch's details",
                        "Details for one illustration or poster: type, folder, permission and its slide list. " + NOTE_UNTRUSTED,
                        "sketch:read", List.of(ToolArg.id("sketchId", "The sketch id", true)),
                        (caller, a) -> getSketch(caller.userId(), a.str("sketchId"))),

                McpTool.readOnly("get_sketch_outline", "Outline of a sketch's contents",
                        "A compact outline of what is on an illustration or poster: slides, how many objects of each type, image count and a few text snippets, "
                                + "plus the `etag` you must quote to edit it. For an illustration you can edit it also says whether the current content is already saved as one of the user's revisions "
                                + "(`revisions.currentSavedAs`): when you have finished changing an illustration and it is null, save it with create_revision. "
                                + "It does NOT return the full scene graph; use list_nodes for individual objects. " + NOTE_UNTRUSTED,
                        "sketch:read", List.of(ToolArg.id("sketchId", "The sketch id", true)),
                        (caller, a) -> {
                            SketchEditor.Snapshot snap = editor.read(caller.userId(), a.str("sketchId"));
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("note", NOTE_UNTRUSTED);
                            out.put("etag", snap.etag());
                            out.put("canEdit", snap.canEdit());
                            out.put("outline", SceneGraphSummarizer.summarize(snap.doc()));
                            if (snap.canEdit() && !snap.poster()) {
                                RevisionService.SavedStatus saved = revisions.savedStatus(caller.userId(), a.str("sketchId"));
                                Map<String, Object> rev = new LinkedHashMap<>();
                                rev.put("latest", revisionRef(saved.latest()));
                                rev.put("currentSavedAs", revisionRef(saved.currentSavedAs()));
                                if (saved.currentSavedAs() == null) {
                                    rev.put("reminder", "The current content is not saved as a revision. When you have finished your changes, call create_revision.");
                                }
                                out.put("revisions", rev);
                            }
                            return out;
                        }),

                McpTool.readOnly("list_nodes", "List the objects on a slide",
                        "List objects (id, type, position, size, colours, text) on one illustration slide or on a poster, a page at a time, so you can "
                                + "target them with update_nodes. Returns the current `etag`. " + NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(ToolArg.id("sketchId", "The sketch id", true),
                                ToolArg.id("slideId", "The slide id (illustrations; default: the first slide)", false),
                                ToolArg.integer("offset", "Skip this many objects", 0, 100000, 0),
                                ToolArg.integer("limit", "Objects to return (max 100)", 1, 100, 50)),
                        (caller, a) -> {
                            SketchEditor.Snapshot snap = editor.read(caller.userId(), a.str("sketchId"));
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("note", NOTE_UNTRUSTED);
                            out.put("etag", snap.etag());
                            out.put("canEdit", snap.canEdit());
                            boolean noSlides = !snap.poster() && !snap.doc().path("layers").isArray();
                            if (noSlides) {
                                out.put("nodes", List.of());
                                out.put("totalNodes", 0);
                                return out;
                            }
                            var graph = SceneOps.graphFor(snap.doc(), snap.poster(), a.str("slideId"));
                            out.put("totalNodes", SceneOps.contentNodeCount(graph));
                            var listed = SceneOps.listNodes(graph, a.integer("offset"), a.integer("limit"));
                            if (snap.poster()) {
                                // a poster section's position is its grid cell, not a pixel position
                                for (var node : listed) {
                                    String nodeId = node.path("id").asText();
                                    JsonNode cell = posterOps.layoutCell(snap.doc(), nodeId);
                                    if (cell != null) node.set("layout", cell);
                                    var share = PosterOps.shareOf(snap.doc(), nodeId);
                                    if (share != null) node.set("share", mapper.valueToTree(share));
                                    // every setting the editor's side panel shows for this node, so it can be adjusted precisely
                                    JsonNode original = graph.path("nodes").path(nodeId);
                                    if (original.isObject()) node.set("style", mapper.valueToTree(PosterOps.styleOf(original)));
                                }
                            }
                            out.put("nodes", listed);
                            return out;
                        }),

                McpTool.readOnly("get_poster_settings", "Get a poster's canvas and spacing settings",
                        "The poster-wide settings the editor shows: canvas size (px, inches, cm), the matching preset if any, canvas colour, whether a background image is set, "
                                + "theme, section gap / content margin / header height (inches), how many sections it has and whether it has a title banner, plus the list of size "
                                + "presets set_poster_canvas accepts. Per-node settings are in list_nodes (`style`, `share`). Returns the current `etag`. " + NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(ToolArg.id("sketchId", "The poster", true)),
                        (caller, a) -> {
                            SketchEditor.Snapshot snap = editor.read(caller.userId(), a.str("sketchId"));
                            if (!snap.poster()) throw new McpToolException("This is an illustration; get_poster_settings is for posters (see get_sketch_outline).");
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("note", NOTE_UNTRUSTED);
                            out.put("etag", snap.etag());
                            out.put("canEdit", snap.canEdit());
                            out.putAll(posterOps.settingsOf(snap.doc()));
                            List<Map<String, Object>> presets = new ArrayList<>();
                            for (PosterOps.CanvasPreset p : PosterOps.CANVAS_PRESETS) {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("id", p.id());
                                m.put("label", p.label());
                                m.put("category", p.category());
                                m.put("size", p.width() + " x " + p.height() + " " + p.unit());
                                presets.add(m);
                            }
                            out.put("canvasPresets", presets);
                            return out;
                        }),

                McpTool.readOnly("list_datasets", "List datasets",
                        "List the user's datasets with their column names and types (no row data). " + NOTE_UNTRUSTED,
                        "dataset:read", List.of(),
                        (caller, a) -> {
                            List<JsonNode> all = content(body(datasets.listDatasets(caller.userId())));
                            return Map.of("note", NOTE_UNTRUSTED,
                                    "datasets", cap(all, 50).stream().map(this::shapeDataset).toList(),
                                    "omitted", omitted(all.size(), 50));
                        }),

                McpTool.readOnly("get_dataset_columns", "Get a dataset's column types",
                        "Column names and detected types (number, category, ...) for a dataset or sub-dataset.",
                        "dataset:read", List.of(ToolArg.id("datasetId", "The dataset or sub-dataset id", true)),
                        (caller, a) -> {
                            List<JsonNode> all = content(body(datasets.getColumnsMetadata(caller.userId(), a.str("datasetId"))));
                            return Map.of("columns", cap(all, 100).stream().map(c -> {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("name", text(c, "name", 80));
                                m.put("type", value(c, "type"));
                                return m;
                            }).toList(), "omitted", omitted(all.size(), 100));
                        }),

                McpTool.readOnly("list_graphs", "List graphs in a sketch",
                        "List the graphs that belong to a sketch (the project a dataset was uploaded into). " + NOTE_UNTRUSTED,
                        "graph:read",
                        List.of(ToolArg.id("sketchId", "The sketch the graphs belong to", true),
                                ToolArg.id("datasetId", "Only graphs of this dataset", false),
                                ToolArg.string("search", "Filter by name", 100), PAGE, SIZE),
                        (caller, a) -> {
                            JsonNode res = body(graphs.listGraphs(caller.userId(), a.str("sketchId"), a.str("datasetId"),
                                    a.str("search"), a.integer("page"), a.integer("size"), "createdAt", "desc"));
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("note", NOTE_UNTRUSTED);
                            out.put("graphs", cap(content(res), a.integer("size")).stream().map(this::shapeGraphSummary).toList());
                            out.put("page", a.integer("page"));
                            out.put("totalElements", value(res, "totalElements"));
                            return out;
                        }),

                McpTool.readOnly("get_graph", "Get a graph's configuration",
                        "A graph's chart type, axes, grouping, filters and style overrides (large style blobs are truncated). " + NOTE_UNTRUSTED,
                        "graph:read", List.of(ToolArg.id("graphId", "The graph id", true)),
                        (caller, a) -> getGraph(caller.userId(), a.str("graphId"))),

                McpTool.readOnly("search_templates", "Search published templates",
                        "Search the community template gallery (posters and illustrations). " + NOTE_UNTRUSTED,
                        "library:read",
                        List.of(ToolArg.string("search", "Search text", 100),
                                ToolArg.enumOf("kind", "Illustration or poster", null, "illustration", "poster"),
                                ToolArg.string("category", "Category name", 60),
                                ToolArg.enumOf("sortBy", "Sort order", "newest", "newest", "popular", "downloads", "name"),
                                PAGE, SIZE),
                        (caller, a) -> {
                            // Not a ternary: `cond ? 1 : cond2 ? 3 : null` would unbox the null and throw.
                            Integer type = null;
                            if ("illustration".equals(a.str("kind"))) type = 1;
                            else if ("poster".equals(a.str("kind"))) type = 3;
                            JsonNode res = body(published.listPublishedTemplates(type, a.str("search"), a.str("category"),
                                    a.str("sortBy"), a.integer("page"), a.integer("size")));
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("note", NOTE_UNTRUSTED);
                            out.put("templates", cap(content(res), a.integer("size")).stream().map(this::shapeTemplate).toList());
                            out.put("page", a.integer("page"));
                            out.put("totalElements", value(res, "totalElements"));
                            return out;
                        }),

                McpTool.readOnly("get_export_status", "Check an export job",
                        "Status of an export job started in SciSketch (PENDING, RUNNING, COMPLETED or FAILED). The download link is intentionally not returned.",
                        "export:create", List.of(ToolArg.id("jobId", "The export job id", true)),
                        (caller, a) -> {
                            JsonNode j = body(exports.getExportJobStatus(caller.userId(), a.str("jobId")));
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("jobId", value(j, "jobId"));
                            out.put("status", value(j, "status"));
                            out.put("format", value(j, "format"));
                            out.put("downloadReady", "COMPLETED".equals(j.path("status").asText())
                                    && !j.path("downloadUrl").asText("").isEmpty());
                            String err = text(j, "errorMessage", 300);
                            out.put("error", err == null || err.isEmpty() ? null : err);
                            return out;
                        }));
    }

    // ---- tool bodies ---------------------------------------------------------------------

    private Object whoami(String userId) {
        JsonNode me = body(auth.me(userId));
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", value(me, "id"));
        user.put("displayName", text(me, "displayName", 80));
        user.put("email", value(me, "email"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user", user);
        out.put("entitlements", optional(() -> bounded(body(entitlements.me(userId)), 2000)));
        out.put("storage", optional(() -> bounded(body(storage.getUsage(userId)), 2000)));
        return out;
    }

    private Object listSketches(String userId, ToolArgs a) {
        String sortBy = a.str("sortBy");
        JsonNode res = body(sketches.listSketches(userId, a.integer("page"), a.integer("size"), sortBy,
                "name".equals(sortBy) ? "asc" : "desc", a.str("search"), null, a.str("folderId")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("sketches", cap(content(res), a.integer("size")).stream().map(this::shapeSketch).toList());
        out.put("page", a.integer("page"));
        out.put("totalElements", res.has("totalElements") ? value(res, "totalElements") : content(res).size());
        return out;
    }

    private Object getSketch(String userId, String sketchId) {
        JsonNode info = body(sketches.getSketch(userId, sketchId));
        JsonNode meta = optional(() -> body(sketches.getSketchMeta(userId, sketchId)), null);
        List<JsonNode> slides = new ArrayList<>();
        if (meta != null && meta.path("slides").isArray()) meta.get("slides").forEach(slides::add);

        Map<String, Object> out = new LinkedHashMap<>(shapeSketch(info));
        out.put("note", NOTE_UNTRUSTED);
        out.put("description", text(info, "description", 400));
        out.put("isOwner", value(info, "isOwner"));
        out.put("slides", cap(slides, 50).stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", value(s, "slideId"));
            m.put("name", text(s, "slideName", 120));
            return m;
        }).toList());
        out.put("slidesOmitted", omitted(slides.size(), 50));
        return out;
    }

    private Object getGraph(String userId, String graphId) {
        JsonNode res = body(graphs.getEditContext(userId, graphId));
        JsonNode g = res.path("graph");
        JsonNode c = res.path("config");
        JsonNode sub = res.path("sub_dataset");

        Map<String, Object> graph = new LinkedHashMap<>();
        graph.put("id", value(g, "id"));
        graph.put("name", text(g, "name", 120));
        graph.put("chartType", value(g, "type"));
        graph.put("datasetId", value(g, "dataset_id"));
        graph.put("filters", bounded(g.path("filters"), 2000));

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("xAxis", value(c, "x_axis"));
        config.put("yAxes", bounded(c.path("y_axes"), 1000));
        config.put("grouping", value(c, "grouping"));
        config.put("category", value(c, "category"));
        config.put("value", value(c, "value"));
        config.put("dataLayout", value(c, "data_layout"));
        config.put("styleOverrides", bounded(c.path("style_overrides"), 3000));

        Map<String, Object> subDataset = new LinkedHashMap<>();
        subDataset.put("id", value(sub, "id"));
        subDataset.put("name", text(sub, "name", 120));
        subDataset.put("tableFormat", value(sub, "table_format"));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("graph", graph);
        out.put("config", config);
        out.put("subDataset", subDataset);
        return out;
    }

    // ---- result shaping (whitelists) ------------------------------------------------------

    private static String typeLabel(JsonNode type) {
        if (!type.isNumber()) return null;
        return switch (type.asInt()) {
            case 1 -> "illustration";
            case 3 -> "poster";
            default -> "type-" + type.asInt();
        };
    }

    private Map<String, Object> shapeSketch(JsonNode s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", value(s, "id"));
        m.put("name", text(s, "name", 120));
        m.put("type", typeLabel(s.path("type")));
        m.put("folderId", value(s, "folderId"));
        m.put("updatedAt", value(s, "updatedAt"));
        m.put("createdAt", value(s, "createdAt"));
        m.put("graphCount", value(s, "graphCount"));
        m.put("permission", value(s, "permission"));
        return m;
    }

    private Map<String, Object> shapeDataset(JsonNode d) {
        JsonNode meta = d.path("project_metadata");
        List<String> columns = new ArrayList<>();
        meta.path("columns").forEach(c -> columns.add(clip(c.asText(), 60)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", value(d, "id"));
        m.put("name", text(d, "name", 120));
        m.put("sketchId", value(d, "project_id"));
        m.put("columns", cap(columns, 40));
        m.put("columnsOmitted", omitted(columns.size(), 40));
        m.put("columnTypes", bounded(meta.path("columnTypes"), 2000));
        m.put("updatedAt", value(d, "updated_at"));
        return m;
    }

    private Map<String, Object> shapeGraphSummary(JsonNode g) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", value(g, "id"));
        m.put("name", text(g, "name", 120));
        m.put("chartType", value(g, "type"));
        m.put("datasetId", value(g, "dataset_id"));
        m.put("datasetName", text(g, "dataset_name", 120));
        m.put("subDatasetName", text(g, "sub_dataset_name", 120));
        m.put("sketchId", value(g, "project_id"));
        m.put("hasImage", !g.path("image_url").isMissingNode() && !g.path("image_url").isNull());
        m.put("updatedAt", value(g, "updated_at"));
        return m;
    }

    private Map<String, Object> shapeTemplate(JsonNode t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", value(t, "id"));
        m.put("title", text(t, "title", 120));
        m.put("kind", typeLabel(t.path("type")));
        m.put("category", text(t, "category", 80));
        m.put("description", text(t, "description", 300));
        m.put("views", value(t, "views"));
        m.put("downloads", value(t, "downloads"));
        return m;
    }

    // ---- plumbing --------------------------------------------------------------------------

    /** Unwraps a controller's response: an error status becomes a model-safe tool error, never the controller's own message. */
    private JsonNode body(ResponseEntity<?> response) {
        if (response.getStatusCode().isError()) {
            throw new McpToolException(McpProtocol.describe(response.getStatusCode().value()));
        }
        Object body = response.getBody();
        return body == null ? mapper.nullNode() : mapper.valueToTree(body);
    }

    private interface Supplier<T> {
        T get() throws Exception;
    }

    private static Object optional(Supplier<Object> supplier) {
        return optional(supplier, "unavailable (the token may lack the needed permission)");
    }

    private static <T> T optional(Supplier<T> supplier, T fallback) {
        try {
            return supplier.get();
        } catch (Exception e) {
            return fallback;
        }
    }
}
