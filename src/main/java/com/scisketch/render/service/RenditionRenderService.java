package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.RenderAssetKind;
import com.scisketch.render.modal.RenderAssetStatus;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchRenderAsset;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.SketchRenderAssetRepository;
import com.scisketch.render.repository.SketchRepository;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Logger;

/**
 * Renders the low-resolution preview of each slide of an illustration (the images the slide popup
 * shows) and stores it in {@code sketch_render_assets}. {@link RenditionService#syncSlides} decides
 * WHICH slides need it (new or changed, status PENDING); this class does the rendering.
 *
 * <h3>How a pass works</h3>
 * Triggered after a save that left slides PENDING, and when the picker finds slides without a preview
 * (a template copy that has not been saved yet, or a failed render). For each PENDING slide of the sketch:
 * <ol>
 *   <li>read the sketch's <b>latest</b> saved scene graph (not a copy captured at trigger time) and take that layer;</li>
 *   <li>render it on the platform at {@value #LOW_LONG_EDGE_PX} px on its longer side (dpi = 96 x 480 / longer side;
 *       a 960 px slide is 48 dpi), with uploaded images inlined as the sketch's owner;</li>
 *   <li>store the PNG as a {@link FileCategory#RENDITION} file (system storage) under a key that contains the content
 *       hash, so a preview is immutable: a changed slide gets a NEW file and the old one is deleted afterwards;</li>
 *   <li>mark the row READY only if its content hash is still the one that was rendered; if the slide changed during
 *       the render it stays PENDING and the next pass picks it up.</li>
 * </ol>
 * A failed render marks the row FAILED with a short message (retried on the next save) and never stops the
 * other slides.
 *
 * <h3>Concurrency</h3>
 * One worker thread. Requests for the same sketch are <b>coalesced</b>: while a pass for a sketch is queued or
 * running, further requests only set a "run again" flag, so a burst of saves costs at most one extra pass.
 * Previews are system storage owned by the sketch owner (the {@code files.user_id} column is NOT NULL) and carry
 * no workspace, so they never count toward anyone's usage.
 */
@Service
public class RenditionRenderService {

    private static final Logger LOGGER = Logger.getLogger(RenditionRenderService.class.getName());

    /** Longer side of a preview, in pixels. */
    static final int LOW_LONG_EDGE_PX = 480;
    /** Most slides rendered in one pass, so one huge deck cannot hold the worker for long; the rest follow on the next pass. */
    static final int MAX_SLIDES_PER_PASS = 60;
    private static final double DEFAULT_SLIDE_W = 960;
    private static final double DEFAULT_SLIDE_H = 672;

    private final SketchRepository sketchRepository;
    private final SketchRenderAssetRepository assetRepository;
    private final FileService fileService;
    private final SketchContent sketchContent;
    private final SceneGraphImageInliner imageInliner;
    private final PlatformRenderClient platformRenderClient;
    private final TransactionTemplate tx;
    private final Executor executor;
    private final ExecutorService ownedExecutor;
    private final String bucket;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** sketchId -> true when another pass was requested while one was queued/running. Presence = a pass is in flight. */
    private final ConcurrentHashMap<String, Boolean> inFlight = new ConcurrentHashMap<>();

    @Autowired
    public RenditionRenderService(SketchRepository sketchRepository,
            SketchRenderAssetRepository assetRepository,
            FileService fileService,
            SketchContent sketchContent,
            SceneGraphImageInliner imageInliner,
            PlatformRenderClient platformRenderClient,
            PlatformTransactionManager transactionManager,
            @Value("${s3.bucket:protein-assets}") String bucket) {
        this(sketchRepository, assetRepository, fileService, sketchContent, imageInliner, platformRenderClient, transactionManager, bucket,
                Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "rendition-render");
                    t.setDaemon(true);
                    return t;
                }), true);
    }

    /** Test constructor: the executor is supplied (a direct executor makes passes synchronous). */
    RenditionRenderService(SketchRepository sketchRepository,
            SketchRenderAssetRepository assetRepository,
            FileService fileService,
            SketchContent sketchContent,
            SceneGraphImageInliner imageInliner,
            PlatformRenderClient platformRenderClient,
            PlatformTransactionManager transactionManager,
            String bucket,
            Executor executor) {
        this(sketchRepository, assetRepository, fileService, sketchContent, imageInliner, platformRenderClient, transactionManager, bucket, executor, false);
    }

    private RenditionRenderService(SketchRepository sketchRepository, SketchRenderAssetRepository assetRepository,
            FileService fileService, SketchContent sketchContent, SceneGraphImageInliner imageInliner, PlatformRenderClient platformRenderClient,
            PlatformTransactionManager transactionManager, String bucket, Executor executor, boolean owned) {
        this.sketchRepository = sketchRepository;
        this.assetRepository = assetRepository;
        this.fileService = fileService;
        this.sketchContent = sketchContent;
        this.imageInliner = imageInliner;
        this.platformRenderClient = platformRenderClient;
        this.tx = new TransactionTemplate(transactionManager);
        this.executor = executor;
        this.ownedExecutor = owned ? (ExecutorService) executor : null;
        this.bucket = bucket;
    }

    @PreDestroy
    void shutdown() {
        if (ownedExecutor != null) {
            ownedExecutor.shutdownNow();
        }
    }

    /**
     * Asks for a pass over the sketch's PENDING slides. Returns immediately. If a pass for this sketch is already
     * queued or running, only marks it to run once more when it finishes.
     */
    public void enqueue(String sketchId) {
        if (inFlight.putIfAbsent(sketchId, Boolean.FALSE) != null) {
            inFlight.put(sketchId, Boolean.TRUE);   // run again after the current pass
            return;
        }
        executor.execute(() -> runPasses(sketchId));
    }

    private void runPasses(String sketchId) {
        try {
            boolean again;
            do {
                inFlight.put(sketchId, Boolean.FALSE);
                try {
                    renderPending(sketchId);
                } catch (Throwable t) {
                    LOGGER.severe("Preview pass for sketch " + sketchId + " failed: " + t);
                }
                again = Boolean.TRUE.equals(inFlight.get(sketchId));
            } while (again);
        } finally {
            inFlight.remove(sketchId);
        }
    }

    /** What a render of one slide needs, captured under a transaction so the render itself runs without one. */
    private record Job(String assetId, String slideId, String hash, Map<String, Object> layer) {
    }

    /** One pass: render every PENDING/FAILED slide of the sketch. Package-private for tests. */
    @SuppressWarnings("unchecked")
    void renderPending(String sketchId) {
        Sketch sketch = sketchRepository.findById(sketchId).orElse(null);
        FileAsset document = sketch == null ? null : sketchContent.live(sketch).orElse(null);
        if (document == null) {
            return;
        }
        List<SketchRenderAsset> pending = new ArrayList<>();
        for (SketchRenderAsset a : assetRepository.findBySketch_IdAndKind(sketchId, RenderAssetKind.SLIDE)) {
            if (a.getStatus() != RenderAssetStatus.READY || a.getLowFile() == null) {
                pending.add(a);
            }
        }
        if (pending.isEmpty()) {
            return;
        }

        Map<String, Object> sceneGraph;
        try (InputStream in = fileService.download(document.getId())) {
            sceneGraph = objectMapper.readValue(new String(in.readAllBytes(), StandardCharsets.UTF_8), Map.class);
        } catch (Exception e) {
            LOGGER.warning("Could not read scene graph of sketch " + sketchId + " for previews: " + e.getMessage());
            return;
        }
        Map<String, Map<String, Object>> layers = new LinkedHashMap<>();
        if (sceneGraph.get("layers") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && m.get("id") != null) {
                    layers.put(String.valueOf(m.get("id")), (Map<String, Object>) m);
                }
            }
        }
        String ownerId = sketch.getOwner().getId();

        int rendered = 0;
        for (SketchRenderAsset asset : pending) {
            if (rendered++ >= MAX_SLIDES_PER_PASS) {
                inFlight.put(sketchId, Boolean.TRUE);   // the rest on the next pass
                break;
            }
            Map<String, Object> layer = layers.get(asset.getItemId());
            if (layer == null) {
                continue;   // the slide is gone from the saved scene graph; the next save's sync removes the row
            }
            renderOne(sketchId, sceneGraph, new Job(asset.getId(), asset.getItemId(), asset.getContentHash(), layer), ownerId);
        }
    }

    private void renderOne(String sketchId, Map<String, Object> sceneGraph, Job job, String ownerId) {
        try {
            double w = positive(job.layer().get("width"), DEFAULT_SLIDE_W);
            double h = positive(job.layer().get("height"), DEFAULT_SLIDE_H);
            double scale = LOW_LONG_EDGE_PX / Math.max(w, h);
            double dpi = Math.round(96 * scale * 1000.0) / 1000.0;

            Map<String, Object> oneSlide = new LinkedHashMap<>(sceneGraph);
            oneSlide.put("layers", new ArrayList<>(List.of(job.layer())));
            imageInliner.inline(oneSlide, ownerId);

            byte[] png = platformRenderClient.renderSlide(oneSlide, job.slideId(), dpi);
            int[] size = ImageImportService.pngSize(png);
            String key = "renditions/" + sketchId + "/" + safe(job.slideId()) + "_"
                    + (job.hash() == null ? "nohash" : job.hash().substring(0, Math.min(12, job.hash().length()))) + ".png";

            tx.executeWithoutResult(status -> {
                SketchRenderAsset row = assetRepository.findById(job.assetId()).orElse(null);
                if (row == null) {
                    return;   // the slide was removed while rendering
                }
                Users owner = row.getSketch().getOwner();
                FileAsset stored = fileService.upload(bucket, key, png, "image/png", owner, FileCategory.RENDITION);
                String previousFileId = row.getLowFile() != null ? row.getLowFile().getId() : null;
                row.setLowFile(stored);
                row.setLowWidth(size[0]);
                row.setLowHeight(size[1]);
                row.setError(null);
                // Only READY if the slide did not change while it was being rendered; otherwise the next pass redoes it.
                row.setStatus(java.util.Objects.equals(row.getContentHash(), job.hash())
                        ? RenderAssetStatus.READY : RenderAssetStatus.PENDING);
                assetRepository.saveAndFlush(row);
                if (previousFileId != null && !previousFileId.equals(stored.getId())) {
                    fileService.delete(previousFileId);
                }
                if (row.getStatus() == RenderAssetStatus.PENDING) {
                    inFlight.put(sketchId, Boolean.TRUE);
                }
            });
        } catch (Throwable t) {
            LOGGER.warning("Preview of slide " + job.slideId() + " in sketch " + sketchId + " failed: " + t.getMessage());
            markFailed(job.assetId(), t.getMessage());
        }
    }

    private void markFailed(String assetId, String message) {
        try {
            tx.executeWithoutResult(status -> assetRepository.findById(assetId).ifPresent(row -> {
                row.setStatus(RenderAssetStatus.FAILED);
                String m = message == null ? "render failed" : message;
                row.setError(m.length() > 1000 ? m.substring(0, 1000) : m);
                assetRepository.save(row);
            }));
        } catch (Throwable t) {
            LOGGER.warning("Could not record preview failure for " + assetId + ": " + t.getMessage());
        }
    }

    private static double positive(Object v, double fallback) {
        return v instanceof Number n && n.doubleValue() > 0 ? n.doubleValue() : fallback;
    }

    private static String safe(String s) {
        String c = s.replaceAll("[^A-Za-z0-9._-]+", "_");
        return c.length() > 80 ? c.substring(0, 80) : c;
    }
}
