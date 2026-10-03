package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchFileRef;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.SketchFileRefRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maintains {@code sketch_file_refs}: the set of stored files a sketch's scene graph points at.
 * {@link FileAccessService} uses it to let people who can VIEW a shared sketch load the images
 * inside it.
 *
 * <h3>What counts as a reference</h3>
 * Every UUID-shaped token found in any string value of the scene graph that is also the id of a
 * row in {@code files}. That deliberately is not "image nodes with a url": files are referenced
 * as {@code /api/s3/download/{id}} URLs (uploads, poster images, protein snapshots, icons) and as
 * bare ids (for example a protein object's PDB file key), and new shapes will add more forms.
 * Matching on the id and confirming it against {@code files} needs no list of property names to
 * keep current. Slide ids and other UUID-like strings that are not file ids are simply ignored
 * by the {@code files} lookup. Inline {@code data:} URLs are skipped (no file, and they can be
 * megabytes long); SVG uploads are converted to path shapes at import and leave no reference.
 *
 * <h3>Who may create a reference (anti-forgery rule)</h3>
 * The scene graph is client-controlled, and a reference <em>grants read access to everyone who
 * can view the sketch</em>. If any UUID a user typed in were recorded, saving a scene graph
 * containing someone else's file id would make that file readable. So a NEW reference is only
 * recorded when the <em>saving user</em> could already read the file
 * ({@link FileAccessService#canRead}): they own it, it is public, or it is already readable
 * through another sketch they can view. References already recorded for the sketch are kept while
 * the id stays in the scene graph, so a collaborator's save never drops the owner's images.
 * Candidates that fail the check are skipped and logged, never fail the save.
 *
 * <h3>Cost</h3>
 * Called on every scene-graph save (autosave is about once a minute): one walk of the JSON, one
 * {@code findAllById} for candidate ids not already recorded, and a diff — unchanged saves write
 * nothing. The number of candidate ids is capped at {@value #MAX_CANDIDATES}.
 */
@Service
public class SketchFileRefService {

    private static final Logger LOGGER = Logger.getLogger(SketchFileRefService.class.getName());

    /** file ids are {@code UUID.randomUUID().toString()} (see FileAsset.onCreate). */
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** Guards the lookup against a scene graph stuffed with ids. A real sketch has far fewer. */
    static final int MAX_CANDIDATES = 2000;

    private final SketchFileRefRepository sketchFileRefRepository;
    private final FileAssetRepository fileAssetRepository;
    private final FileAccessService fileAccessService;
    private final FileService fileService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SketchFileRefService(SketchFileRefRepository sketchFileRefRepository,
            FileAssetRepository fileAssetRepository,
            FileAccessService fileAccessService,
            FileService fileService) {
        this.sketchFileRefRepository = sketchFileRefRepository;
        this.fileAssetRepository = fileAssetRepository;
        this.fileAccessService = fileAccessService;
        this.fileService = fileService;
    }

    /** Outcome of one sync, for logging and tests. */
    public record SyncResult(int added, int removed, int skipped, int total) {
    }

    /**
     * Rebuilds the sketch's reference set from its scene graph.
     *
     * @param savingUserId the user performing the save (owner or an editor) — decides which new
     *                     references are allowed, see the class doc
     * @param sceneGraph   the parsed scene graph (nested {@link Map}s and {@link List}s)
     */
    @Transactional
    public SyncResult syncRefs(String sketchId, String savingUserId, Object sceneGraph) {
        Set<String> candidates = extractCandidateIds(sceneGraph);
        Set<String> existing = new HashSet<>(sketchFileRefRepository.findFileIdsBySketchId(sketchId));

        // Still-present, already-recorded references: kept untouched.
        // Recorded references no longer in the scene graph: removed.
        List<String> stale = new ArrayList<>();
        for (String fileId : existing) {
            if (!candidates.contains(fileId)) {
                stale.add(fileId);
            }
        }
        if (!stale.isEmpty()) {
            sketchFileRefRepository.deleteBySketchIdAndFileIds(sketchId, stale);
        }

        // New candidates: only ids that are real files the saving user may already read.
        Set<String> fresh = new LinkedHashSet<>(candidates);
        fresh.removeAll(existing);
        int added = 0;
        int skipped = 0;
        if (!fresh.isEmpty()) {
            List<SketchFileRef> toInsert = new ArrayList<>();
            for (FileAsset file : fileAssetRepository.findAllById(fresh)) {
                if (fileAccessService.canRead(file, savingUserId)) {
                    toInsert.add(new SketchFileRef(sketchId, file.getId()));
                } else {
                    skipped++;
                    LOGGER.info("Not recording reference to file " + file.getId() + " for sketch " + sketchId
                            + ": saving user " + savingUserId + " cannot read it");
                }
            }
            if (!toInsert.isEmpty()) {
                sketchFileRefRepository.saveAll(toInsert);
                added = toInsert.size();
            }
        }
        return new SyncResult(added, stale.size(), skipped, candidates.size());
    }

    /** How many sketches reference this file — backs the "used in N sketches" guard before deleting an upload. */
    public long usageCount(String fileId) {
        return sketchFileRefRepository.countByFileId(fileId);
    }

    /**
     * One-off rebuild for a sketch saved before this feature existed: reads its stored scene graph
     * and syncs it as the sketch's owner. Files the owner cannot read (for example images copied
     * in from another user's sketch long ago) are skipped, exactly as they would be on a save.
     *
     * @return the sync result, or {@code null} if the sketch has no stored scene graph or it is unreadable
     */
    @Transactional
    public SyncResult backfillSketch(Sketch sketch) {
        if (sketch.getFile() == null) {
            return null;
        }
        try (InputStream in = fileService.download(sketch.getFile().getId())) {
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object parsed = objectMapper.readValue(json, Object.class);
            return syncRefs(sketch.getId(), sketch.getOwner().getId(), parsed);
        } catch (Exception e) {
            LOGGER.warning("Could not backfill file references for sketch " + sketch.getId() + ": " + e.getMessage());
            return null;
        }
    }

    /**
     * Collects every lower-cased UUID-shaped token found in the string values of a parsed JSON
     * tree (map values and list items; map keys are ignored). Pure and static so the scan can be
     * unit-tested without any Spring context. Stops collecting at {@value #MAX_CANDIDATES}.
     */
    static Set<String> extractCandidateIds(Object node) {
        Set<String> ids = new LinkedHashSet<>();
        collect(node, ids);
        return ids;
    }

    private static void collect(Object node, Set<String> ids) {
        if (ids.size() >= MAX_CANDIDATES) {
            return;
        }
        if (node instanceof Map<?, ?> map) {
            for (Object value : map.values()) {
                collect(value, ids);
            }
        } else if (node instanceof Iterable<?> items) {
            for (Object item : items) {
                collect(item, ids);
            }
        } else if (node instanceof String text) {
            if (text.startsWith("data:")) {
                return;
            }
            Matcher matcher = UUID_PATTERN.matcher(text);
            while (matcher.find() && ids.size() < MAX_CANDIDATES) {
                ids.add(matcher.group().toLowerCase(Locale.ROOT));
            }
        }
    }
}
