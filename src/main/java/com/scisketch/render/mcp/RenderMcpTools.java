package com.scisketch.render.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.controller.v1.GraphController;
import com.scisketch.render.mcp.scene.SketchEditor;
import com.scisketch.render.modal.Dataset;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Graph;
import com.scisketch.render.repository.DatasetRepository;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.PlatformRenderClient;
import com.scisketch.render.service.SceneGraphImageInliner;
import com.scisketch.render.service.SlideRenderPrep;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;

/**
 * Lets Claude (and the user) SEE things: a graph drawn from its saved settings, an illustration slide, and a way to
 * store a graph's preview picture. Rendering goes through the same platform service the web app's image import and
 * export use, so what Claude sees is what the editor draws; graph requests are built by {@link GraphChartRequest},
 * a parity-tested port of the client's own builder.
 *
 * <p>These are expensive (a headless browser or matplotlib run), so each draws on the tighter "heavy" rate-limit bucket.
 * Returned pictures are capped in size.</p>
 */
@Component
public class RenderMcpTools implements McpToolProvider {
    private static final int MAX_ROWS = 20_000;
    /** Shared by render_graph and add_image: what drawing a chart for a placement means. */
    static final String PLACE_WIDTH_DESC = "Draw the chart for a slide placement this many slide pixels wide: the figure is made that size (px / 96 inches), so text keeps its real "
            + "point size where it ends up (1 pt = 1.33 px; the default 10 pt ticks are 13 px). Without it the chart is drawn about 9 in wide and scaled down to wherever it is "
            + "placed, which shrinks its text with it";
    static final ToolArg SHOW_CHART_TITLE = ToolArg.enumOf("showChartTitle", "yes (default) draws the chart's title; no leaves it out (a slide usually has its own heading)", "yes", "yes", "no");

    private static final ToolArg DPI_GRAPH = ToolArg.integer("dpi", "Resolution: 72-200 (default 100)", 72, 200, 100);

    private final ObjectMapper mapper;
    private final GraphController graphs;
    private final DatasetRepository datasets;
    private final GraphRepository graphRepository;
    private final FileService fileService;
    private final PlatformRenderClient platform;
    private final SceneGraphImageInliner inliner;
    private final SlideRenderPrep slidePrep;
    private final SketchEditor editor;
    private final AccessControlService access;
    private final TransactionTemplate tx;
    private final String bucket;

    public RenderMcpTools(ObjectMapper mapper, GraphController graphs, DatasetRepository datasets, GraphRepository graphRepository,
            FileService fileService, PlatformRenderClient platform, SceneGraphImageInliner inliner, SlideRenderPrep slidePrep, SketchEditor editor,
            AccessControlService access, TransactionTemplate tx, @Value("${s3.bucket:protein-assets}") String bucket) {
        this.mapper = mapper;
        this.graphs = graphs;
        this.datasets = datasets;
        this.graphRepository = graphRepository;
        this.fileService = fileService;
        this.platform = platform;
        this.inliner = inliner;
        this.slidePrep = slidePrep;
        this.editor = editor;
        this.access = access;
        this.tx = tx;
        this.bucket = bucket;
    }

    @Override
    public List<McpTool> tools() {
        return List.of(
                McpTool.readOnly("render_graph", "See a graph",
                        "Draw a graph from its saved settings (chart type, columns, filters, style) and return the picture so you can look at it. "
                                + "Use it to check that a graph shows what the user asked for. " + NOTE_UNTRUSTED,
                        "graph:read", List.of(ToolArg.id("graphId", "The graph to draw", true), DPI_GRAPH,
                                ToolArg.number("placeWidth", PLACE_WIDTH_DESC, 96, 4000, false),
                                ToolArg.number("placeHeight", "With placeWidth: the height in slide pixels it will be placed at (default: the chart's own proportions)", 96, 4000, false),
                                SHOW_CHART_TITLE),
                        (caller, a) -> renderGraph(caller.userId(), a.str("graphId"), a.integer("dpi"),
                                PlatformRenderClient.ChartFigure.forPlacement(a.has("placeWidth") ? a.number("placeWidth") : null,
                                        a.has("placeHeight") ? a.number("placeHeight") : null, !"no".equals(a.str("showChartTitle"))))).asHeavy(),

                McpTool.readOnly("render_slide", "See an illustration slide",
                        "Draw one slide of an illustration and return the picture so you can check your own edits (layout, overlaps, text that "
                                + "does not fit). For posters use render_poster. " + NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(ToolArg.id("sketchId", "The illustration", true),
                                ToolArg.id("slideId", "The slide (default: the first)", false),
                                ToolArg.integer("dpi", "Resolution: 48-192 (96 = the slide's own pixel size)", 48, 192, 96)),
                        (caller, a) -> renderSlide(caller.userId(), a.str("sketchId"), a.str("slideId"), a.integer("dpi"))).asHeavy(),

                McpTool.readOnly("render_poster", "See a poster",
                        "Draw the whole poster (title banner, sections, text, images, as laid out in the poster editor) and return the picture, "
                                + "so you can check the layout before and after your edits: empty or crowded sections, text that does not fit, "
                                + "contrast. For illustrations use render_slide. " + NOTE_UNTRUSTED,
                        "sketch:read",
                        List.of(ToolArg.id("sketchId", "The poster", true),
                                ToolArg.integer("maxSide", "Size in pixels of the picture's longest side: 600-2000 (default 1400)", 600, 2000, 1400)),
                        (caller, a) -> renderPoster(caller.userId(), a.str("sketchId"), a.integer("maxSide"))).asHeavy(),

                McpTool.write("save_graph_preview", "Draw a graph and store it as its preview",
                        "Draw a graph (as render_graph does) and store the picture as the graph's preview image, so it shows in the sketch and in "
                                + "SciSketch without anyone opening the graph editor. Replaces the current preview; the previous image file is kept "
                                + "because other sketches may use it.",
                        "graph:write", true,
                        List.of(ToolArg.id("graphId", "The graph", true), DPI_GRAPH),
                        (caller, a) -> savePreview(caller.userId(), a.str("graphId"), a.integer("dpi"))).asHeavy());
    }

    // ---- graph ---------------------------------------------------------------------------------------

    private record Rendered(byte[] png, Graph graph, String name, String chartType, int rows) {
    }

    /** A graph's chart request, built from its saved settings, ready to be drawn at any resolution. */
    record GraphDraw(String chartType, Map<String, Object> body, String name, String type, int rows) {
    }

    private Rendered draw(String userId, String graphId, int dpi) {
        return draw(userId, graphId, dpi, null);
    }

    private Rendered draw(String userId, String graphId, int dpi, PlatformRenderClient.ChartFigure figure) {
        GraphDraw d = prepare(userId, graphId);
        byte[] png = figure == null ? platform.renderChart(d.chartType(), d.body(), dpi) : platform.renderChart(d.chartType(), d.body(), dpi, figure);
        Graph graph = graphRepository.findById(graphId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found"));
        return new Rendered(png, graph, d.name(), d.type(), d.rows());
    }

    /** Reads the graph (VIEW check) and builds the request the platform draws it from; throws if it can't be drawn. */
    GraphDraw prepare(String userId, String graphId) {
        // The controller applies the VIEW check and gives the saved config exactly as the editor reads it.
        JsonNode ctx = McpSupport.body(mapper, graphs.getEditContext(userId, graphId));
        JsonNode g = ctx.path("graph");
        JsonNode c = ctx.path("config");
        String type = g.path("type").asText();

        List<String> yAxes = new ArrayList<>();
        c.path("y_axes").forEach(y -> yAxes.add(y.asText()));
        GraphChartRequest.Config config = new GraphChartRequest.Config(
                orEmpty(c, "x_axis"), yAxes.isEmpty() ? "" : yAxes.get(0), orEmpty(c, "grouping"), orEmpty(c, "category"),
                orEmpty(c, "value"), c.path("data_layout").asText("long").isEmpty() ? "long" : c.path("data_layout").asText("long"), yAxes);

        Dataset dataset = datasets.findById(g.path("dataset_id").asText())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found"));
        List<Map<String, Object>> rows = loadRows(ctx.path("sub_dataset").path("file_path").asText(null), dataset);

        GraphChartRequest.Result request = GraphChartRequest.build(type, g.path("name").asText(), config, c.path("style_overrides"),
                g.path("filters"), rows);
        if (request == null) {
            String hint = GraphChartRequest.SUPPORTED.contains(type)
                    ? "Check that the graph has all the columns its chart type needs, and that its filters leave some rows."
                    : "This chart type cannot be drawn from MCP yet.";
            throw new McpToolException("This graph can't be drawn from its saved settings. " + hint);
        }
        Map<String, Object> body = mapper.convertValue(request.body(), new TypeReference<Map<String, Object>>() { });
        return new GraphDraw(request.chartType(), body, g.path("name").asText(), type, rows.size());
    }

    private Object renderGraph(String userId, String graphId, int dpi, PlatformRenderClient.ChartFigure figure) {
        Rendered r = draw(userId, graphId, dpi, figure);
        String fit = figure == null ? "" : figure.widthIn() == null ? ", title " + (figure.showTitle() ? "shown" : "left out")
                : " for a placement " + Math.round(figure.widthIn() * 96) + (figure.heightIn() == null ? " px wide" : "x" + Math.round(figure.heightIn() * 96) + " px")
                        + (figure.showTitle() ? "" : ", title left out");
        return new McpImage(r.png(), "Graph \"" + McpBounds.clip(r.name(), 80) + "\" (" + r.chartType() + "), drawn from " + r.rows() + " data rows at " + dpi + " dpi" + fit + ".");
    }

    private Object savePreview(String userId, String graphId, int dpi) {
        Rendered r = draw(userId, graphId, dpi);
        Dataset dataset = r.graph().getDataset();
        String projectId = dataset == null ? null : dataset.getProjectId();
        if (projectId == null || projectId.isBlank()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found");
        access.requireAccess(ResourceType.SKETCH, projectId, userId, AccessLevel.EDIT);

        String fileId = tx.execute(status -> {
            Graph graph = graphRepository.findById(graphId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found"));
            // Owned by the dataset's owner, as the editor's own preview images are, so everyone who can see the sketch can load it.
            FileAsset file = fileService.upload(bucket, "graphs/" + UUID.randomUUID().toString().replace("-", "") + ".png",
                    r.png(), "image/png", graph.getDataset().getOwner(), FileCategory.GRAPH);
            graph.setImageFile(file);
            graphRepository.save(graph);
            return file.getId();
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("graphId", graphId);
        out.put("chartType", r.chartType());
        out.put("previewFileId", fileId);
        out.put("bytes", r.png().length);
        out.put("saved", true);
        return out;
    }

    /**
     * Best effort: draw the graph and store the picture as its preview, so the graph editor and sketches show it right away (the editor only
     * draws a preview when the user acts in it, never just by opening a graph). Returns a short status for the tool result; never throws,
     * because the graph change itself already succeeded.
     */
    String tryStorePreview(String userId, String graphId) {
        try {
            savePreview(userId, graphId, 100);
            return "Drawn and saved: it shows in the graph editor and sketches now.";
        } catch (McpToolException e) {
            return "Not drawn yet (" + McpBounds.clip(e.getMessage(), 160) + ") - it appears once the graph is opened and drawn in SciSketch.";
        } catch (RuntimeException e) {
            return "Not drawn yet (the render service was unavailable); call save_graph_preview to retry.";
        }
    }

    /** Rows of the graph's sub-dataset if it has any, otherwise of the dataset itself (as the editor does). */
    private List<Map<String, Object>> loadRows(String subDatasetFileId, Dataset dataset) {
        List<Map<String, Object>> rows = subDatasetFileId == null ? List.of() : readRows(subDatasetFileId);
        if (rows.isEmpty() && dataset.getFile() != null) rows = readRows(dataset.getFile().getId());
        if (rows.size() > MAX_ROWS) throw new McpToolException("This dataset has too many rows to draw through MCP (limit " + MAX_ROWS + ").");
        return rows;
    }

    private List<Map<String, Object>> readRows(String fileId) {
        try (InputStream in = fileService.download(fileId)) {
            JsonNode root = mapper.readTree(in);
            JsonNode arr = null;
            for (String key : new String[] {"data", "rows", "subdatasetdata"}) {
                if (root.path(key).isArray() && !root.path(key).isEmpty()) {
                    arr = root.get(key);
                    break;
                }
            }
            List<Map<String, Object>> out = new ArrayList<>();
            if (arr == null) return out;
            for (JsonNode r : arr) {
                if (!r.isObject()) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                r.fields().forEachRemaining(e -> {
                    JsonNode v = e.getValue();
                    m.put(e.getKey(), v.isNull() ? null : v.isNumber() ? (Object) v.doubleValue() : v.isBoolean() ? (Object) v.booleanValue() : v.asText());
                });
                out.add(m);
                if (out.size() > MAX_ROWS) break;
            }
            return out;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new McpToolException("The dataset's data could not be read.");
        }
    }

    // ---- illustration slide ----------------------------------------------------------------------------

    /** One slide of an illustration ready for the renderer: the whole document reduced to that slide, uploaded pictures inlined for this user. */
    record PreparedSlide(Map<String, Object> document, String slideId, String title, String sketchName, JsonNode layer) {
    }

    PreparedSlide prepareSlide(String userId, String sketchId, String slideId) {
        SketchEditor.Snapshot snap = editor.read(userId, sketchId);   // VIEW check + parsed content
        if (snap.poster()) throw new McpToolException("This is a poster; use render_poster to draw it.");
        JsonNode layers = snap.doc().path("layers");
        if (!layers.isArray() || layers.isEmpty()) throw new McpToolException("This illustration has no content yet, so there is nothing to draw.");
        SlideRenderPrep.Prepared slide = slidePrep.prepare(snap.doc(), userId, slideId, null);
        if (slide == null) throw new McpToolException("Slide not found. Use get_sketch_outline to see the slide ids.");
        return new PreparedSlide(slide.document(), slide.slideId(), slide.title(), snap.name(), slide.layer());
    }

    private Object renderSlide(String userId, String sketchId, String slideId, int dpi) {
        PreparedSlide slide = prepareSlide(userId, sketchId, slideId);
        byte[] png = platform.renderSlide(slide.document(), slide.slideId(), dpi);
        return new McpImage(png, "Slide \"" + McpBounds.clip(slide.title(), 80) + "\" of \"" + McpBounds.clip(slide.sketchName(), 80) + "\" at " + dpi + " dpi (96 = native size).");
    }

    // ---- poster ----------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Object renderPoster(String userId, String sketchId, int maxSide) {
        SketchEditor.Snapshot snap = editor.read(userId, sketchId);   // VIEW check + parsed content
        if (!snap.poster()) throw new McpToolException("This is an illustration; use render_slide to draw it.");
        JsonNode doc = snap.doc();
        double w = doc.path("width").asDouble(4608);
        double h = doc.path("height").asDouble(3456);
        if (w < 1 || h < 1) throw new McpToolException("This poster has no valid size, so it can't be drawn.");
        // dpi 96 = native pixel size, so scale the longest side down to roughly maxSide pixels.
        double dpi = Math.max(8, Math.min(600, 96.0 * maxSide / Math.max(w, h)));

        Map<String, Object> copy = mapper.convertValue(doc, new TypeReference<LinkedHashMap<String, Object>>() { });
        for (String stray : new String[] {"layers", "slides"}) {   // see PosterOps.dropStrayLayers
            if (copy.get(stray) instanceof List<?> l && l.isEmpty()) copy.remove(stray);
        }
        inliner.inline(copy, userId);   // fresh throwaway copy; resolves the user's own uploaded images for the renderer
        // The poster is one "slide" whose id is the document's own id (the renderer's poster mode).
        String id = doc.path("id").asText("").isEmpty() ? "slide-0" : doc.path("id").asText();
        byte[] png = platform.renderSlide(copy, id, dpi);
        return new McpImage(png, "Poster \"" + McpBounds.clip(snap.name(), 80) + "\" (" + Math.round(w) + "x" + Math.round(h)
                + " px), shown at " + Math.round(w * dpi / 96) + "x" + Math.round(h * dpi / 96) + " px.");
    }

    private static String orEmpty(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? "" : v.asText();
    }
}
