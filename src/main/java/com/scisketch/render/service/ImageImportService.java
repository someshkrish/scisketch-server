package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Graph;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.repository.SketchRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Imports a slide or a graph into a sketch (poster or illustration) as a NEW, independent PNG at the
 * resolution the user chose. The result is an ordinary upload ({@link FileCategory#UPLOAD}) owned by
 * the importer: it shares nothing with the source, so editing, unsharing or deleting the source never
 * changes it, and it counts toward the importer's own storage.
 *
 * <h3>Flow (both kinds)</h3>
 * <ol>
 *   <li>per-user rate limit ({@link ImportRateLimiter});</li>
 *   <li>the requested dpi is clamped to the caller's plan ({@link Entitlement#clampDpi}, the same rule
 *       exports use) and must be at least {@value #MIN_DPI};</li>
 *   <li>access: EDIT on the sketch the image goes into, VIEW on the source;</li>
 *   <li>storage: {@link StorageQuotaService} refuses if the estimated file would not fit;</li>
 *   <li>render on the platform ({@link PlatformRenderClient});</li>
 *   <li>store as an upload under {@code uploads/{userId}/...} and return its id, url and pixel size.</li>
 * </ol>
 *
 * <h3>Slide</h3>
 * With a frame size the dpi is the resolution inside that frame, see {@link #planSlide}. The source's <b>last saved</b> scene graph is read server-side (autosave is about a minute, so the
 * image can be up to that far behind the editor) and reduced to the one requested slide. Uploaded
 * images inside it are inlined as the importing user ({@link SceneGraphImageInliner}), so a file the
 * user may not read cannot leak into the render. The scene graph is only a transient render input and
 * is never stored.
 *
 * <h3>Graph</h3>
 * The client builds the chart request (the same function the graph page uses) from the graph's saved
 * config, style and sub-dataset rows, which it can read because it has VIEW on the graph's sketch;
 * the server re-renders that request at the chosen dpi. The request body is the caller's own data, so
 * it grants nothing beyond what they already hold; {@code graphId} is only used to authorise and to
 * name the file.
 */
@Service
public class ImageImportService {

    static final int MIN_DPI = 24;
    private static final long MAX_PNG_BYTES = 150L * 1024 * 1024;
    /** The platform renders at most dpi 600 = 6.25x a slide's native size. */
    static final double MAX_SCALE = 600.0 / 96.0;
    /** Longest side and total pixels of an imported slide: bounds memory in the browser and in the PNG stitch. */
    static final double MAX_SIDE_PX = 12_000;
    static final double MAX_PIXELS = 100_000_000;
    /**
     * Slide PNGs: about 0.5 MB per megapixel as a deliberately generous estimate. Flat illustration art is
     * far smaller (a 25 MP slide of shapes was measured at 0.5 MB, about 0.02 MB per megapixel) and photos are
     * larger, so this is the typical-to-heavy end, used for the storage pre-check and the size shown to the user.
     */
    static final double MB_PER_MEGAPIXEL = 0.5;
    /** Charts are flat colour and compress extremely well (a 2700 x 1650 chart measured 0.05 MB). */
    static final double MB_PER_MEGAPIXEL_CHART = 0.1;
    /** Most chart builders draw a 9 x 5.5 in figure; used only for the size estimate. */
    static final double CHART_FIGURE_W_IN = 9;
    static final double CHART_FIGURE_H_IN = 5.5;
    private static final double DEFAULT_SLIDE_W = 960;
    private static final double DEFAULT_SLIDE_H = 672;

    private final AccessControlService accessControlService;
    private final SketchRepository sketchRepository;
    private final GraphRepository graphRepository;
    private final FileService fileService;
    private final SketchContent sketchContent;
    private final SceneGraphImageInliner imageInliner;
    private final PlatformRenderClient platformRenderClient;
    private final EntitlementService entitlementService;
    private final CurrentOrgResolver currentOrgResolver;
    private final StorageQuotaService storageQuotaService;
    private final ImportRateLimiter rateLimiter;
    private final String bucket;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ImageImportService(AccessControlService accessControlService,
            SketchRepository sketchRepository,
            GraphRepository graphRepository,
            FileService fileService,
            SketchContent sketchContent,
            SceneGraphImageInliner imageInliner,
            PlatformRenderClient platformRenderClient,
            EntitlementService entitlementService,
            CurrentOrgResolver currentOrgResolver,
            StorageQuotaService storageQuotaService,
            ImportRateLimiter rateLimiter,
            @Value("${s3.bucket:protein-assets}") String bucket) {
        this.accessControlService = accessControlService;
        this.sketchRepository = sketchRepository;
        this.graphRepository = graphRepository;
        this.fileService = fileService;
        this.sketchContent = sketchContent;
        this.imageInliner = imageInliner;
        this.platformRenderClient = platformRenderClient;
        this.entitlementService = entitlementService;
        this.currentOrgResolver = currentOrgResolver;
        this.storageQuotaService = storageQuotaService;
        this.rateLimiter = rateLimiter;
        this.bucket = bucket;
    }

    /**
     * What the client needs to place the new image. {@code dpi} is the resolution the image really
     * has (for a slide placed in a frame: its pixels divided by the inches it occupies in that
     * frame); {@code requestedDpi} is what the caller asked for after the plan clamp, and
     * {@code capped} is true when the image had to be rendered smaller than requested (size limits).
     */
    public record ImportedImage(String fileId, String url, int width, int height, int dpi, int requestedDpi,
                                boolean capped, double sizeMb, String name) {
    }

    /** How a slide will be rendered: the platform dpi (96 = native), expected pixels and the dpi it reaches. */
    record SlidePlan(double platformDpi, long width, long height, int effectiveDpi, boolean capped, double estimatedMb) {
    }

    @SuppressWarnings("unchecked")
    public ImportedImage importSlide(Users user, String targetSketchId, String sourceSketchId, String slideId, int requestedDpi,
            Double frameWidthIn, Double frameHeightIn) {
        String userId = user.getId();
        rateLimiter.check(userId);
        int dpi = clampDpi(user, requestedDpi);
        accessControlService.requireAccess(ResourceType.SKETCH, targetSketchId, userId, AccessLevel.EDIT);
        accessControlService.requireAccess(ResourceType.SKETCH, sourceSketchId, userId, AccessLevel.VIEW);

        Sketch source = sketchRepository.findById(sourceSketchId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found"));
        if (source.getType() == null || source.getType() == 3 || source.getType() == 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not an illustration");
        }
        FileAsset document = sketchContent.forReader(source, userId).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This illustration has no saved content yet"));

        Map<String, Object> sceneGraph;
        try (InputStream in = fileService.download(document.getId())) {
            sceneGraph = objectMapper.readValue(new String(in.readAllBytes(), StandardCharsets.UTF_8), Map.class);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not read the illustration");
        }
        Map<String, Object> layer = findLayer(sceneGraph, slideId);
        if (layer == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Slide not found");
        }

        SlidePlan plan = planSlide(number(layer.get("width"), DEFAULT_SLIDE_W), number(layer.get("height"), DEFAULT_SLIDE_H),
                dpi, frameWidthIn, frameHeightIn);
        storageQuotaService.requireRoom(entitlementService.resolve(user, currentOrgResolver.resolve(userId)),
                currentOrgResolver.resolve(userId), plan.estimatedMb());

        Map<String, Object> oneSlide = new LinkedHashMap<>(sceneGraph);
        oneSlide.put("layers", new ArrayList<>(List.of(layer)));
        imageInliner.inline(oneSlide, userId);

        byte[] png = platformRenderClient.renderSlide(oneSlide, slideId, plan.platformDpi());
        Object title = layer.get("title");
        String slideLabel = title != null && !String.valueOf(title).isBlank() ? String.valueOf(title) : slideId;
        return store(user, source.getName() + " - " + slideLabel, plan.effectiveDpi(), dpi, plan.capped(), png);
    }

    /**
     * Works out how to render a slide so the result has the requested resolution.
     *
     * <p>With a frame (the poster's image frame, in inches) the requested dpi is the resolution
     * <em>in that frame</em>: the slide is fitted inside the frame (contain) and rendered with
     * {@code pixels = placed inches x dpi}. Without a frame (illustration use) {@code dpi} is relative
     * to the slide's own size at 96 px per inch, so 96 is native and 300 is 3.125x.</p>
     *
     * <p>The scale is capped so the image stays renderable: at most the platform's maximum (6.25x),
     * at most {@value #MAX_SIDE_PX} px on a side and {@code MAX_PIXELS} in total. When a cap bites,
     * {@code capped} is true and {@code effectiveDpi} is what was actually reached.</p>
     */
    static SlidePlan planSlide(double slideW, double slideH, int dpi, Double frameWidthIn, Double frameHeightIn) {
        boolean hasFrame = frameWidthIn != null && frameHeightIn != null && frameWidthIn > 0 && frameHeightIn > 0;
        double scale = hasFrame
                ? Math.min(frameWidthIn * dpi / slideW, frameHeightIn * dpi / slideH)
                : dpi / 96.0;
        double cap = Math.min(MAX_SCALE, Math.min(MAX_SIDE_PX / slideW, Math.min(MAX_SIDE_PX / slideH, Math.sqrt(MAX_PIXELS / (slideW * slideH)))));
        boolean capped = scale > cap;
        scale = Math.min(scale, cap);
        long w = Math.round(slideW * scale);
        long h = Math.round(slideH * scale);
        double placedWidthIn = hasFrame ? Math.min(frameWidthIn, frameHeightIn * slideW / slideH) : slideW / 96.0;
        int effective = (int) Math.round(w / placedWidthIn);
        double mb = Math.max(0.2, (w * (double) h) / 1_000_000.0 * MB_PER_MEGAPIXEL);
        return new SlidePlan(Math.round(96 * scale * 1000.0) / 1000.0, w, h, effective, capped, mb);
    }

    private static double number(Object v, double fallback) {
        return v instanceof Number n && n.doubleValue() > 0 ? n.doubleValue() : fallback;
    }

    public ImportedImage importGraph(Users user, String targetSketchId, String graphId, String chartType,
            Map<String, Object> chartBody, int requestedDpi) {
        return importGraph(user, targetSketchId, graphId, chartType, chartBody, requestedDpi, null);
    }

    /** As above, drawn for a placement (figure size / no title): see {@link PlatformRenderClient.ChartFigure}; null = the chart's own size. */
    public ImportedImage importGraph(Users user, String targetSketchId, String graphId, String chartType,
            Map<String, Object> chartBody, int requestedDpi, PlatformRenderClient.ChartFigure figure) {
        String userId = user.getId();
        if (chartType == null || chartType.isBlank() || chartBody == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "chartType and body are required");
        }
        rateLimiter.check(userId);
        int dpi = clampDpi(user, requestedDpi);
        accessControlService.requireAccess(ResourceType.SKETCH, targetSketchId, userId, AccessLevel.EDIT);

        Graph graph = graphRepository.findById(graphId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found"));
        String projectId = graph.getDataset() != null ? graph.getDataset().getProjectId() : null;
        if (projectId == null || projectId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found");
        }
        accessControlService.requireAccess(ResourceType.SKETCH, projectId, userId, AccessLevel.VIEW);

        storageQuotaService.requireRoom(entitlementService.resolve(user, currentOrgResolver.resolve(userId)),
                currentOrgResolver.resolve(userId), estimateChartMb(dpi));

        byte[] png = figure == null ? platformRenderClient.renderChart(chartType, chartBody, dpi) : platformRenderClient.renderChart(chartType, chartBody, dpi, figure);
        return store(user, graph.getName(), dpi, dpi, false, png);
    }

    /**
     * Copies a graph's SAVED preview picture (the image the graph editor stored) into a new upload for the importer, for graphs
     * that cannot be re-drawn at a chosen resolution. Same checks as {@link #importGraph}: EDIT on the target, VIEW on the graph's sketch.
     */
    public ImportedImage importSavedGraphImage(Users user, String targetSketchId, String graphId) {
        String userId = user.getId();
        rateLimiter.check(userId);
        accessControlService.requireAccess(ResourceType.SKETCH, targetSketchId, userId, AccessLevel.EDIT);
        Graph graph = graphRepository.findById(graphId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found"));
        String projectId = graph.getDataset() != null ? graph.getDataset().getProjectId() : null;
        if (projectId == null || projectId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found");
        }
        accessControlService.requireAccess(ResourceType.SKETCH, projectId, userId, AccessLevel.VIEW);
        FileAsset saved = graph.getImageFile();
        if (saved == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This graph has no saved image");
        }
        double mb = saved.getSizeMb() == null ? 1 : saved.getSizeMb();
        storageQuotaService.requireRoom(entitlementService.resolve(user, currentOrgResolver.resolve(userId)),
                currentOrgResolver.resolve(userId), mb);
        byte[] bytes;
        try (InputStream in = fileService.download(saved.getId())) {
            bytes = in.readNBytes((int) MAX_PNG_BYTES + 1);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not read the graph's image");
        }
        if (bytes.length > MAX_PNG_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "The graph's image is too large");
        }
        String contentType = saved.getContentType() == null || saved.getContentType().isBlank() ? "image/png" : saved.getContentType();
        String ext = contentType.contains("jpeg") ? ".jpg" : contentType.contains("webp") ? ".webp" : ".png";
        String name = safeFileName(graph.getName()) + ext;
        FileAsset file = fileService.upload(bucket, "uploads/" + userId + "/" + UUID.randomUUID() + "_" + name, bytes, contentType, user, FileCategory.UPLOAD);
        int[] size = pngSize(bytes);
        return new ImportedImage(file.getId(), "/api/s3/download/" + file.getId(), size[0], size[1], 0, 0, false,
                bytes.length / (1024.0 * 1024.0), name);
    }

    // ---- helpers -----------------------------------------------------------------------

    private int clampDpi(Users user, int requestedDpi) {
        if (requestedDpi < MIN_DPI) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "dpi must be at least " + MIN_DPI);
        }
        return entitlementService.resolve(user, currentOrgResolver.resolve(user.getId())).clampDpi(requestedDpi);
    }

    /** Rough size of a chart imported at {@code dpi} (pixels = figure inches x dpi); for the storage pre-check. */
    static double estimateChartMb(int dpi) {
        double megapixels = CHART_FIGURE_W_IN * dpi * CHART_FIGURE_H_IN * dpi / 1_000_000.0;
        return Math.max(0.1, megapixels * MB_PER_MEGAPIXEL_CHART);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findLayer(Map<String, Object> sceneGraph, String slideId) {
        Object layers = sceneGraph.get("layers");
        if (!(layers instanceof List<?> list)) {
            return null;
        }
        for (Object o : list) {
            if (o instanceof Map<?, ?> m && slideId.equals(m.get("id") == null ? null : String.valueOf(m.get("id")))) {
                return (Map<String, Object>) m;
            }
        }
        return null;
    }

    private ImportedImage store(Users user, String baseName, int dpi, int requestedDpi, boolean capped, byte[] png) {
        if (png.length > MAX_PNG_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "The rendered image is too large. Choose a lower resolution.");
        }
        String name = safeFileName(baseName + " (" + dpi + " dpi)") + ".png";
        String key = "uploads/" + user.getId() + "/" + UUID.randomUUID() + "_" + name;
        FileAsset file = fileService.upload(bucket, key, png, "image/png", user, FileCategory.UPLOAD);
        int[] size = pngSize(png);
        return new ImportedImage(file.getId(), "/api/s3/download/" + file.getId(), size[0], size[1], dpi, requestedDpi, capped,
                png.length / (1024.0 * 1024.0), name);
    }

    static String safeFileName(String value) {
        String cleaned = value == null ? "" : value.replaceAll("[^A-Za-z0-9._() -]+", "_").trim();
        if (cleaned.length() > 120) {
            cleaned = cleaned.substring(0, 120);
        }
        return cleaned.isBlank() ? "image" : cleaned;
    }

    /** Width and height read from the PNG header without decoding the pixels (a 600 dpi slide is tens of MB). */
    static int[] pngSize(byte[] png) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(png))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return new int[] {0, 0};
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                return new int[] {reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            return new int[] {0, 0};
        }
    }
}
