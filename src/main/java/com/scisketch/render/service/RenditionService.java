package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.RenderAssetKind;
import com.scisketch.render.modal.RenderAssetStatus;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchRenderAsset;
import com.scisketch.render.repository.SketchRenderAssetRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Keeps {@code sketch_render_assets} in step with an illustration's slides: one row per slide
 * with its name, order and a content hash. The picker lists slides from this table, so it must
 * exist for every saved illustration whether or not a preview image has been rendered yet.
 *
 * <h3>What this class does</h3>
 * {@link #syncSlides} runs on every scene-graph save (about once a minute while editing) and
 * upserts the rows by {@code (sketch, SLIDE, slideId)}:
 * <ul>
 *   <li>new slide: row created, status PENDING;</li>
 *   <li>slide content changed (hash differs): status PENDING, so the preview is re-rendered; the
 *       previous preview file is kept meanwhile (a slightly stale image beats a blank card);</li>
 *   <li>slide unchanged: nothing written (no churn for an unchanged save);</li>
 *   <li>slide removed: row deleted and its preview file deleted.</li>
 * </ul>
 * It does <b>not</b> render anything. The returned {@link SlideSyncResult#pendingSlideIds()} is what
 * the platform rendition job (a later step) will consume.
 *
 * <h3>Content hash</h3>
 * SHA-256 (hex, 64 chars = the column width) of the slide's JSON serialised with map keys in sorted
 * order, so the same content always hashes the same regardless of key order. The non-visual fields
 * {@code active} (which slide is selected) and {@code order} are left out: before that, merely clicking
 * another slide, or two open editors disagreeing about the selected slide, marked every slide changed and
 * re-rendered every preview on every save. Any other transient field the client adds to a slide would
 * still cause extra re-renders (a cost, never a correctness problem).
 */
@Service
public class RenditionService {

    private static final Logger LOGGER = Logger.getLogger(RenditionService.class.getName());

    private final SketchRenderAssetRepository sketchRenderAssetRepository;
    private final FileService fileService;
    private final SketchContent sketchContent;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ObjectMapper canonicalMapper = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    public RenditionService(SketchRenderAssetRepository sketchRenderAssetRepository, FileService fileService,
            SketchContent sketchContent) {
        this.sketchRenderAssetRepository = sketchRenderAssetRepository;
        this.fileService = fileService;
        this.sketchContent = sketchContent;
    }

    /** Outcome of one slide sync, for logging, tests and the (later) render job. */
    public record SlideSyncResult(int created, int updated, int removed, int unchanged, List<String> pendingSlideIds) {
    }

    /**
     * Upserts the slide rows of an illustration from its parsed scene graph (layers = slides).
     * Scene graphs without a {@code layers} list (posters) are ignored.
     */
    @Transactional
    public SlideSyncResult syncSlides(Sketch sketch, Map<String, Object> sceneGraph) {
        Object layersObj = sceneGraph == null ? null : sceneGraph.get("layers");
        if (!(layersObj instanceof List<?> layers)) {
            return new SlideSyncResult(0, 0, 0, 0, List.of());
        }

        Map<String, SketchRenderAsset> existing = new LinkedHashMap<>();
        for (SketchRenderAsset row : sketchRenderAssetRepository.findBySketch_IdAndKind(sketch.getId(), RenderAssetKind.SLIDE)) {
            existing.put(row.getItemId(), row);
        }

        int created = 0;
        int updated = 0;
        int unchanged = 0;
        List<SketchRenderAsset> toSave = new ArrayList<>();
        List<String> pending = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < layers.size(); i++) {
            if (!(layers.get(i) instanceof Map<?, ?> layer)) {
                continue;
            }
            String slideId = layer.get("id") != null ? String.valueOf(layer.get("id")) : "slide-" + i;
            if (!seen.add(slideId)) {
                LOGGER.warning("Duplicate slide id '" + slideId + "' in sketch " + sketch.getId() + "; keeping the first");
                continue;
            }
            String name = layer.get("title") != null && !String.valueOf(layer.get("title")).isBlank()
                    ? String.valueOf(layer.get("title")) : "Slide " + (i + 1);
            if (name.length() > 255) {
                name = name.substring(0, 255);
            }
            String hash = hashOf(layer);

            SketchRenderAsset row = existing.remove(slideId);
            if (row == null) {
                row = new SketchRenderAsset();
                row.setSketch(sketch);
                row.setKind(RenderAssetKind.SLIDE);
                row.setItemId(slideId);
                row.setItemName(name);
                row.setPosition(i);
                row.setContentHash(hash);
                row.setStatus(RenderAssetStatus.PENDING);
                toSave.add(row);
                pending.add(slideId);
                created++;
                continue;
            }

            boolean contentChanged = !hash.equals(row.getContentHash());
            boolean metaChanged = !name.equals(row.getItemName()) || !Integer.valueOf(i).equals(row.getPosition());
            if (contentChanged) {
                row.setContentHash(hash);
                row.setStatus(RenderAssetStatus.PENDING);
                row.setError(null);
                pending.add(slideId);
            }
            if (metaChanged) {
                row.setItemName(name);
                row.setPosition(i);
            }
            if (contentChanged || metaChanged) {
                toSave.add(row);
                updated++;
            } else {
                unchanged++;
                // A previous render that failed or was never completed is retried on the next save.
                if (row.getStatus() != RenderAssetStatus.READY) {
                    pending.add(slideId);
                }
            }
        }

        // Whatever is left in `existing` is a slide that no longer exists.
        List<String> orphanedFileIds = new ArrayList<>();
        for (SketchRenderAsset gone : existing.values()) {
            if (gone.getLowFile() != null) {
                orphanedFileIds.add(gone.getLowFile().getId());
            }
        }
        if (!toSave.isEmpty()) {
            sketchRenderAssetRepository.saveAll(toSave);
        }
        if (!existing.isEmpty()) {
            sketchRenderAssetRepository.deleteAll(existing.values());
            sketchRenderAssetRepository.flush();
            // Rows first, files second: low_file_id is a FK to files.
            for (String fileId : orphanedFileIds) {
                fileService.delete(fileId);
            }
        }
        return new SlideSyncResult(created, updated, existing.size(), unchanged, pending);
    }

    /**
     * Makes sure an illustration has slide rows: a copy made from a template gets a scene-graph
     * file but no slide rows until its first save, so when it has none they are built from its
     * stored scene graph. Idempotent and cheap (one count) once rows exist. Used lazily by the
     * slide-list endpoint so such an illustration works without waiting for its first save.
     */
    @Transactional
    public void ensureSlideRows(Sketch sketch) {
        FileAsset document = sketchContent.live(sketch).orElse(null);
        if (document == null
                || sketchRenderAssetRepository.countBySketch_IdAndKind(sketch.getId(), RenderAssetKind.SLIDE) > 0) {
            return;
        }
        try (InputStream in = fileService.download(document.getId())) {
            @SuppressWarnings("unchecked")
            Map<String, Object> sceneGraph = objectMapper.readValue(new String(in.readAllBytes(), StandardCharsets.UTF_8), Map.class);
            syncSlides(sketch, sceneGraph);
        } catch (Exception e) {
            LOGGER.warning("Could not build slide rows for sketch " + sketch.getId() + ": " + e.getMessage());
        }
    }

    /** Slide fields that say nothing about what the slide looks like: which slide is selected and its order. */
    private static final Set<String> NON_VISUAL_KEYS = Set.of("active", "order");

    private String hashOf(Map<?, ?> layer) {
        try {
            // Hash only what affects the picture. `active` flips whenever the user clicks another slide (and
            // differs between two open editors), and `order` is tracked as `position`; neither must trigger a re-render.
            Map<Object, Object> visual = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : layer.entrySet()) {
                if (!NON_VISUAL_KEYS.contains(String.valueOf(e.getKey()))) {
                    visual.put(e.getKey(), e.getValue());
                }
            }
            byte[] json = canonicalMapper.writeValueAsBytes(visual);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Could not hash slide", e);
        }
    }
}
