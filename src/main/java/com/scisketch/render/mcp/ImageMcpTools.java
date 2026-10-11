package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.controller.S3Controller;
import com.scisketch.render.mcp.scene.PosterOps;
import com.scisketch.render.mcp.scene.SceneOps;
import com.scisketch.render.mcp.scene.SketchEditor;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileAccessService;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.ImageImportService;
import com.scisketch.render.service.PlatformRenderClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;
import static com.scisketch.render.mcp.McpBounds.cap;
import static com.scisketch.render.mcp.McpBounds.clip;
import static com.scisketch.render.mcp.McpBounds.content;
import static com.scisketch.render.mcp.McpBounds.value;

/**
 * Pictures on illustrations and posters. Three places an image can come from, all reaching the sketch as one of the user's own
 * uploads ({@code /api/s3/download/<fileId>}, exactly what the editor's "Add image" produces):
 * <ul>
 *   <li>an existing upload ({@code list_uploads} then {@code fileId}), which is also how a picture the user has put into SciSketch's
 *       Uploads panel reaches Claude: files attached to a chat cannot be passed through a tool;</li>
 *   <li>an illustration slide ({@code sourceSketchId} + {@code sourceSlideId}), drawn as a PNG at the chosen resolution;</li>
 *   <li>a graph ({@code graphId}), re-drawn from its data at the chosen resolution, or its saved preview picture.</li>
 * </ul>
 * Slides and graphs go through {@link ImageImportService}, the same code the web app's import dialogs use: same access checks
 * (EDIT on the target, VIEW on the source), plan DPI clamp, storage quota and import rate limit. The result is a NEW file that shares
 * nothing with the source. No URL fetching: a tool that downloads arbitrary addresses is an SSRF and exfiltration channel.
 */
@Component
public class ImageMcpTools implements McpToolProvider {
    private static final String EDITOR_NOTE = "Saved straight to the sketch; if the user has it open in the editor their next autosave can overwrite it, "
            + "so ask them to close or reload it first.";
    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/webp");
    private static final double MAX_SOURCE_MB = 25;

    private static final ToolArg SKETCH_ID = ToolArg.id("sketchId", "The sketch to add the image to", true);
    private static final ToolArg ETAG = ToolArg.requiredString("etag",
            "The `etag` from your latest get_sketch_outline / list_nodes / edit result.", 32);
    private static final List<ToolArg> SOURCE = List.of(
            ToolArg.id("fileId", "SOURCE 1: one of the user's uploaded images (from list_uploads)", false),
            ToolArg.id("sourceSketchId", "SOURCE 2: an illustration whose slide is imported as a picture (use with sourceSlideId)", false),
            ToolArg.id("sourceSlideId", "The slide of sourceSketchId to import (from get_sketch_outline)", false),
            ToolArg.id("graphId", "SOURCE 3: a graph, drawn as a picture (from list_graphs)", false),
            ToolArg.enumOf("graphImage", "For graphId: redraw it at `dpi` from its data (default), or use its saved preview picture", "redraw", "redraw", "saved"),
            ToolArg.integer("dpi", "Resolution for imported slides and re-drawn graphs: 72-300 (default 200); capped by the user's plan", 72, 300, 200));

    private final ObjectMapper mapper;
    private final S3Controller uploads;
    private final FileAccessService fileAccess;
    private final FileService fileService;
    private final ImageImportService imports;
    private final RenderMcpTools renders;
    private final UsersRepository users;
    private final SketchEditor editor;
    private final PosterOps posters;

    public ImageMcpTools(ObjectMapper mapper, S3Controller uploads, FileAccessService fileAccess, FileService fileService,
            ImageImportService imports, RenderMcpTools renders, UsersRepository users, SketchEditor editor, PosterOps posters) {
        this.mapper = mapper;
        this.uploads = uploads;
        this.fileAccess = fileAccess;
        this.fileService = fileService;
        this.imports = imports;
        this.renders = renders;
        this.users = users;
        this.editor = editor;
        this.posters = posters;
    }

    @Override
    public List<McpTool> tools() {
        List<ToolArg> illustrationArgs = new ArrayList<>(List.of(SKETCH_ID, ETAG,
                ToolArg.id("slideId", "The slide to put it on (default: the first slide)", false),
                ToolArg.number("x", "Left edge in slide pixels (default 40)", -5000, 5000, false),
                ToolArg.number("y", "Top edge in slide pixels (default 40)", -5000, 5000, false),
                ToolArg.number("width", "Width in slide pixels; the height follows the picture's proportions unless you also give it", 1, 20000, false),
                ToolArg.number("height", "Height in slide pixels", 1, 20000, false)));
        illustrationArgs.addAll(SOURCE);
        illustrationArgs.add(ToolArg.enumOf("graphFit", "For a redrawn graph: placement (default) draws the chart at the size it is placed (width x height, 480 px wide if not given), so its text keeps "
                + "its real point size on the slide (1 pt = 1.33 px: the default 10 pt ticks are 13 px); native draws it about 9 in wide and scales it down, which shrinks its text with it",
                "placement", "placement", "native"));
        illustrationArgs.add(RenderMcpTools.SHOW_CHART_TITLE);

        List<ToolArg> posterArgs = new ArrayList<>(List.of(SKETCH_ID, ETAG,
                ToolArg.id("sectionId", "The section (or title banner) to add the image frame to, from list_nodes", true),
                ToolArg.enumOf("fit", "How the picture sits in its frame: contain = whole picture visible (default), cover = fills the frame and may crop, fill = stretches",
                        "contain", "contain", "cover", "fill")));
        posterArgs.add(RenderMcpTools.SHOW_CHART_TITLE);
        posterArgs.add(ToolArg.id("replaceNodeId", "Swap the picture in this EXISTING frame (the editor's Change image) instead of adding a new frame: it keeps its fit, zoom and offset. "
                + "Give the frame's own section as sectionId", false));
        posterArgs.addAll(SOURCE);

        List<ToolArg> backgroundArgs = List.of(SKETCH_ID, ETAG,
                ToolArg.enumOf("action", "set (default) puts one of the user's uploads behind the whole poster; clear removes the background image", "set", "set", "clear"),
                ToolArg.id("fileId", "For action=set: one of the user's uploaded images (from list_uploads)", false));

        return List.of(
                McpTool.readOnly("list_uploads", "List the user's uploaded images",
                        "The images in the user's SciSketch Uploads panel, newest first. Use a result's fileId with add_image / add_poster_image. "
                                + "To give Claude a picture from outside SciSketch, the user uploads it in the Uploads panel first (a file attached to "
                                + "a chat can't be passed through a tool). " + NOTE_UNTRUSTED,
                        "library:read",
                        List.of(ToolArg.string("search", "Filter by file name", 100),
                                ToolArg.integer("page", "0-based page number", 0, 1000, 0),
                                ToolArg.integer("size", "Items per page (max 25)", 1, 25, 10)),
                        (caller, a) -> {
                            JsonNode res = McpSupport.body(mapper, uploads.listUploads(caller.userId(), a.integer("page"), a.integer("size"), a.str("search")));
                            List<Map<String, Object>> items = new ArrayList<>();
                            for (JsonNode f : cap(content(res), a.integer("size"))) {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("fileId", value(f, "fileId"));
                                m.put("name", McpBounds.text(f, "name", 120));
                                m.put("contentType", McpBounds.text(f, "contentType", 60));
                                m.put("sizeMb", value(f, "sizeMb"));
                                m.put("createdAt", value(f, "createdAt"));
                                items.add(m);
                            }
                            Map<String, Object> out = new LinkedHashMap<>();
                            out.put("note", NOTE_UNTRUSTED);
                            out.put("uploads", items);
                            out.put("page", a.integer("page"));
                            out.put("totalElements", value(res, "totalElements"));
                            return out;
                        }),

                McpTool.write("add_image", "Add a picture to an illustration slide",
                        "Put a picture on an illustration slide: one of the user's uploads (fileId), another illustration's slide (sourceSketchId + "
                                + "sourceSlideId) or a graph (graphId). Give exactly ONE source. Slides and graphs are drawn as a new picture at `dpi`, "
                                + "which counts toward the user's storage. Without width/height the picture is fitted to 480 px keeping its proportions; "
                                + "move or resize it later with update_nodes, and check the result with render_slide. " + EDITOR_NOTE,
                        "sketch:write", false, illustrationArgs,
                        (caller, a) -> addImage(caller.userId(), a)).asHeavy(),

                McpTool.write("add_poster_image", "Add a picture to a poster section",
                        "Add an image frame, already showing the picture, at the bottom of a poster section's content area: one of the user's uploads "
                                + "(fileId), an illustration slide (sourceSketchId + sourceSlideId) or a graph (graphId). Give exactly ONE source. The frame "
                                + "takes its share of the section automatically; add a caption underneath with add_poster_text kind=caption, and check the "
                                + "layout with render_poster. Up to " + PosterOps.MAX_CONTENT_PER_SECTION + " blocks per section. " + EDITOR_NOTE,
                        "sketch:write", false, posterArgs,
                        (caller, a) -> addPosterImage(caller.userId(), a)).asHeavy(),

                McpTool.write("set_poster_background_image", "Set or clear the poster's background image",
                        "The canvas bar's background-image button: put one of the user's uploaded pictures behind all the sections (it is drawn at the canvas size), or clear it. "
                                + "Use a subtle, light picture (text sits on the sections' own backgrounds, which stay on top). Pictures from outside SciSketch must be uploaded first "
                                + "(list_uploads). Saved straight to the poster; if the user has it open in the editor their next autosave can overwrite it, so ask them to close it first.",
                        "sketch:write", false, backgroundArgs,
                        (caller, a) -> setBackground(caller.userId(), a)));
    }

    // ---- placing -------------------------------------------------------------------------------------

    private Object addImage(String userId, ToolArgs a) {
        String sketchId = a.str("sketchId");
        SketchEditor.Snapshot pre = editor.requireEditable(userId, sketchId, a.str("etag"));
        if (pre.poster()) throw new McpToolException("This is a poster; use add_poster_image.");
        Placed image = resolve(userId, sketchId, a, true);

        SketchEditor.EditResult r = editor.edit(userId, sketchId, a.str("etag"), (doc, poster) -> {
            if (poster) throw new McpToolException("This is a poster; use add_poster_image.");
            SceneOps.bootstrapIllustration(doc);
            ObjectNode graph = SceneOps.graphFor(doc, false, a.str("slideId"));
            double[] size = placedSize(a, image);
            String id = SceneOps.addImage(graph, image.url(), image.width(), image.height(), size[0] > 0 ? size[0] : null, size[1] > 0 ? size[1] : null,
                    a.has("x") ? a.number("x") : 40, a.has("y") ? a.number("y") : 40);
            ObjectNode props = (ObjectNode) graph.path("nodes").path(id).path("properties");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nodeId", id);
            m.put("slideId", a.has("slideId") ? a.str("slideId") : doc.path("layers").path(0).path("id").asText());
            m.put("width", props.path("width").asDouble());
            m.put("height", props.path("height").asDouble());
            return m;
        });
        return result(r, image);
    }

    /** Placed when none is asked for: the width SceneOps gives a picture without one (and the width a graph is drawn for). */
    static final double DEFAULT_PLACED_WIDTH = 480;

    /**
     * The width / height (0 = not given) to place {@code image} at. A chart drawn for a placement and given BOTH width and height is placed INSIDE that
     * box keeping the picture's proportions: it was drawn at about that shape, but the figure is tight-cropped, so stretching it to the box would
     * distort the text a little.
     */
    private static double[] placedSize(ToolArgs a, Placed image) {
        double w = a.has("width") ? a.number("width") : 0, h = a.has("height") ? a.number("height") : 0;
        if (image.origin().startsWith("graph (redrawn for") && w > 0 && h > 0 && image.width() > 0 && image.height() > 0) {
            double scale = Math.min(w / image.width(), h / image.height());
            return new double[] {image.width() * scale, image.height() * scale};
        }
        return new double[] {w, h};
    }

    private Object addPosterImage(String userId, ToolArgs a) {
        String sketchId = a.str("sketchId");
        SketchEditor.Snapshot pre = editor.requireEditable(userId, sketchId, a.str("etag"));
        if (!pre.poster()) throw new McpToolException("This is an illustration; use add_image.");
        Placed image = resolve(userId, sketchId, a, false);

        SketchEditor.EditResult r = editor.edit(userId, sketchId, a.str("etag"), (doc, poster) -> {
            if (!poster) throw new McpToolException("This is an illustration; use add_image.");
            posters.bootstrap(doc);
            if (a.has("replaceNodeId")) return posters.replaceImage(doc, a.str("replaceNodeId"), image.fileId(), image.url(), image.width(), image.height());
            return posters.addImage(doc, a.str("sectionId"), image.fileId(), image.url(), image.width(), image.height(), a.str("fit"));
        });
        return result(r, image);
    }

    private Object setBackground(String userId, ToolArgs a) {
        String sketchId = a.str("sketchId");
        SketchEditor.Snapshot pre = editor.requireEditable(userId, sketchId, a.str("etag"));
        if (!pre.poster()) throw new McpToolException("Only posters have a background image.");
        boolean clear = "clear".equals(a.str("action"));
        Placed image = null;
        if (!clear) {
            if (!a.has("fileId")) throw new McpToolException("Give the fileId of one of the user's uploads (list_uploads), or action=clear.");
            image = fromUpload(userId, a.str("fileId"), false);
        }
        final Placed chosen = image;
        SketchEditor.EditResult r = editor.edit(userId, sketchId, a.str("etag"), (doc, poster) -> {
            if (!poster) throw new McpToolException("Only posters have a background image.");
            posters.bootstrap(doc);
            posters.setBackgroundImage(doc, chosen == null ? null : chosen.url());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("backgroundImage", chosen == null ? "cleared" : "set");
            return m;
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("etag", r.etag());
        @SuppressWarnings("unchecked") Map<String, Object> res = (Map<String, Object>) r.result();
        out.putAll(res);
        if (chosen != null) out.put("fileId", chosen.fileId());
        out.put("saved", true);
        return out;
    }

    @SuppressWarnings("unchecked")
    private Object result(SketchEditor.EditResult r, Placed image) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("etag", r.etag());
        out.putAll((Map<String, Object>) r.result());
        out.put("fileId", image.fileId());
        out.put("imagePixels", image.width() > 0 ? image.width() + "x" + image.height() : "unknown");
        out.put("source", image.origin());
        out.put("saved", true);
        return out;
    }

    // ---- sources ------------------------------------------------------------------------------------------

    private record Placed(String fileId, String url, int width, int height, String origin) {
    }

    private Placed resolve(String userId, String targetSketchId, ToolArgs a, boolean needSize) {
        int given = (a.has("fileId") ? 1 : 0) + (a.has("sourceSketchId") ? 1 : 0) + (a.has("graphId") ? 1 : 0);
        if (given != 1) {
            throw new McpToolException("Give exactly one image source: fileId, sourceSketchId with sourceSlideId, or graphId.");
        }
        if (a.has("sourceSlideId") && !a.has("sourceSketchId")) throw new McpToolException("sourceSlideId goes with sourceSketchId.");

        if (a.has("fileId")) return fromUpload(userId, a.str("fileId"), needSize);

        Users user = users.findById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized"));
        ImageImportService.ImportedImage img;
        String origin;
        if (a.has("sourceSketchId")) {
            if (!a.has("sourceSlideId")) throw new McpToolException("sourceSketchId needs sourceSlideId (see get_sketch_outline for the slide ids).");
            img = imports.importSlide(user, targetSketchId, a.str("sourceSketchId"), a.str("sourceSlideId"), a.integer("dpi"), null, null);
            origin = "slide";
        } else if ("saved".equals(a.str("graphImage"))) {
            img = imports.importSavedGraphImage(user, targetSketchId, a.str("graphId"));
            origin = "graph (saved preview)";
        } else {
            RenderMcpTools.GraphDraw d = renders.prepare(userId, a.str("graphId"));
            boolean showTitle = !"no".equals(a.str("showChartTitle"));
            boolean fit = needSize && !"native".equals(a.str("graphFit"));   // an illustration: we know the size it is placed at
            // a lone height draws the figure by its height (the width follows); neither = the default placement width
            Double placedW = fit ? (a.has("width") ? a.number("width") : a.has("height") ? null : (Double) DEFAULT_PLACED_WIDTH) : null;
            Double placedH = fit && a.has("height") ? a.number("height") : null;
            img = imports.importGraph(user, targetSketchId, a.str("graphId"), d.chartType(), d.body(), a.integer("dpi"),
                    PlatformRenderClient.ChartFigure.forPlacement(placedW, placedH, showTitle));
            origin = !fit ? "graph (redrawn)" : "graph (redrawn for a " + (placedW != null ? Math.round(placedW) + (placedH != null ? "x" + Math.round(placedH) : "") + " px" : "height " + Math.round(placedH) + " px") + " placement)";
        }
        return new Placed(img.fileId(), img.url(), img.width(), img.height(), origin);
    }

    /** An existing upload: must be the caller's readable image upload, and its pixel size is read from the header only. */
    private Placed fromUpload(String userId, String fileId, boolean needSize) {
        FileAsset file = fileAccess.requireReadable(fileId, userId);
        if (file.getCategory() != FileCategory.UPLOAD) {
            throw new McpToolException("That file is not an uploaded image. Use list_uploads to find image fileIds.");
        }
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase(java.util.Locale.ROOT);
        if (!IMAGE_TYPES.contains(type)) {
            throw new McpToolException("Only PNG, JPEG and WebP images can be placed (this file is " + clip(type.isBlank() ? "unknown" : type, 40) + ").");
        }
        if (file.getSizeMb() != null && file.getSizeMb() > MAX_SOURCE_MB) {
            throw new McpToolException("That image is larger than " + (int) MAX_SOURCE_MB + " MB.");
        }
        int[] size = readSize(fileId);
        if (needSize && (size[0] <= 0 || size[1] <= 0)) {
            throw new McpToolException("This image's size could not be read, so it can't be placed with the right proportions. Use a PNG or JPEG.");
        }
        return new Placed(file.getId(), "/api/s3/download/" + file.getId(), size[0], size[1], "upload");
    }

    /** Width and height from the image header (no pixel decoding); {0,0} when the format is not readable here (e.g. WebP). */
    private int[] readSize(String fileId) {
        try (InputStream in = fileService.download(fileId); ImageInputStream iis = ImageIO.createImageInputStream(in)) {
            if (iis == null) return new int[] {0, 0};
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) return new int[] {0, 0};
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis);
                return new int[] {reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            return new int[] {0, 0};
        }
    }
}
