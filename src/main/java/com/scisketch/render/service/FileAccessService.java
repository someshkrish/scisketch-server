package com.scisketch.render.service;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.repository.DatasetRepository;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.repository.SketchFileRefRepository;
import com.scisketch.render.repository.SketchRenderAssetRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.SubDatasetRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Read-access decision for a stored file: "may this caller read this file's bytes?".
 *
 * <p>This is the single check behind every client-facing download ({@code S3Controller.download})
 * and behind export-time image inlining ({@code ExportService}). It replaces
 * {@code FileService.requireOwned} for those callers, which only allowed the owner or a public
 * file and therefore made every image inside a <em>shared</em> sketch unreadable to the people it
 * was shared with. {@code requireOwned} and {@code requireOwnedByKey} stay for callers that must
 * remain owner-only (for example the chart-export {@code options.key} check).</p>
 *
 * <p><b>Rule: files inherit access from the sketches that contain them.</b> A file is readable
 * when ANY of these holds, checked cheapest first:</p>
 * <ol>
 *   <li>it is public ({@code files.is_public}) — the only rule that applies without a signed-in
 *       user, e.g. published-template thumbnails;</li>
 *   <li>the caller owns it;</li>
 *   <li>it is a {@link FileCategory#RENDITION} preview and the caller can VIEW the sketch the
 *       preview belongs to ({@code sketch_render_assets});</li>
 *   <li>any other file, and the caller can VIEW a sketch that contains it, where "contains" is any of:
 *       it is listed in {@code sketch_file_refs} (an image/protein/icon in the scene graph); it is
 *       that sketch's thumbnail; or it is the rendered image of a graph in that sketch. The last
 *       two are in no scene graph, so the reference list cannot cover them. Likewise a dataset's data file
 *       and a graph's sub-dataset file (the filtered rows a graph is drawn from) are readable by anyone who
 *       can VIEW the sketch the dataset belongs to.</li>
 * </ol>
 *
 * <p>Whether the caller "can VIEW the sketch" is never re-derived here — it is
 * {@link AccessControlService#resolveSketchAccess}, the one sharing engine, evaluated on every
 * request. So direct shares, org shares, folder inheritance (highest grant wins), share links and
 * revocation all apply to images with no extra logic, and a revoked share stops working on the
 * very next request.</p>
 *
 * <p>Read-only by construction: a match grants read access to the bytes, never write or delete.
 * No cache: sharing state is read live (the app has no caching layer, by decision).</p>
 */
@Service
public class FileAccessService {

    /**
     * Upper bound on how many referencing sketches are tested per request. A file used in more
     * sketches than this is still checked against the oldest {@value} — it bounds the worst-case
     * cost of one image request, and real files are referenced by a handful of sketches.
     */
    static final int MAX_SKETCHES_CHECKED = 50;

    private final FileAssetRepository fileAssetRepository;
    private final SketchFileRefRepository sketchFileRefRepository;
    private final SketchRenderAssetRepository sketchRenderAssetRepository;
    private final SketchRepository sketchRepository;
    private final GraphRepository graphRepository;
    private final DatasetRepository datasetRepository;
    private final SubDatasetRepository subDatasetRepository;
    private final AccessControlService accessControlService;

    public FileAccessService(FileAssetRepository fileAssetRepository,
            SketchFileRefRepository sketchFileRefRepository,
            SketchRenderAssetRepository sketchRenderAssetRepository,
            SketchRepository sketchRepository,
            GraphRepository graphRepository,
            DatasetRepository datasetRepository,
            SubDatasetRepository subDatasetRepository,
            AccessControlService accessControlService) {
        this.fileAssetRepository = fileAssetRepository;
        this.sketchFileRefRepository = sketchFileRefRepository;
        this.sketchRenderAssetRepository = sketchRenderAssetRepository;
        this.sketchRepository = sketchRepository;
        this.graphRepository = graphRepository;
        this.datasetRepository = datasetRepository;
        this.subDatasetRepository = subDatasetRepository;
        this.accessControlService = accessControlService;
    }

    /** 404 when the file does not exist, 403 when it exists but the caller may not read it. */
    public FileAsset requireReadable(String fileId, String userId) {
        FileAsset file = fileAssetRepository.findById(fileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found"));
        if (!canRead(file, userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return file;
    }

    /** The decision itself, without throwing — also used when deciding which references a save may record. */
    public boolean canRead(FileAsset file, String userId) {
        if (file.isPublic()) {
            return true;
        }
        if (userId == null || userId.isBlank()) {
            return false;
        }
        if (file.getUser() != null && userId.equals(file.getUser().getId())) {
            return true;
        }
        Pageable cap = PageRequest.of(0, MAX_SKETCHES_CHECKED);
        String fileId = file.getId();
        if (file.getCategory() == FileCategory.RENDITION) {
            return canViewAny(sketchRenderAssetRepository.findSketchIdsByLowFileId(fileId, cap), userId);
        }
        // Cheapest/most common first; each later lookup only runs if the earlier ones did not grant access.
        return canViewAny(sketchFileRefRepository.findSketchIdsByFileId(fileId, cap), userId)
                || canViewAny(sketchRepository.findIdsByThumbnailFileId(fileId, cap), userId)
                || canViewAny(graphRepository.findProjectIdsByImageFileId(fileId, cap), userId)
                || canViewAny(subDatasetRepository.findProjectIdsByFileId(fileId, cap), userId)
                || canViewAny(datasetRepository.findProjectIdsByFileId(fileId, cap), userId);
    }

    /** True when the caller has at least VIEW on any of the sketches (stops at the first that grants it). */
    private boolean canViewAny(List<String> sketchIds, String userId) {
        for (String sketchId : sketchIds) {
            if (accessControlService.resolveSketchAccess(sketchId, userId).atLeast(AccessLevel.VIEW)) {
                return true;
            }
        }
        return false;
    }
}
