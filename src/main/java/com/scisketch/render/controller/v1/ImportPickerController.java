package com.scisketch.render.controller.v1;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.Graph;
import com.scisketch.render.modal.RenderAssetKind;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchRenderAsset;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.repository.SketchMetaRepository;
import com.scisketch.render.repository.SketchRenderAssetRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.RenditionRenderService;
import com.scisketch.render.service.RenditionService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Read-only, paginated lists behind the import pickers: the poster's "From illustration" and
 * "From graph" modals and the illustration Graphs panel. Every list is a Spring {@link Page}
 * (same JSON shape as {@code /sketch/v1/list} and {@code /sketch/v1/shared-with-me}) with a
 * default page size of {@value #DEFAULT_SIZE} and a hard maximum of {@value #MAX_SIZE}.
 *
 * <h3>Scoping</h3>
 * Everything is limited to what the caller may see: {@code scope=mine} is the caller's own
 * sketches in their active workspace (same rule as "My files"), {@code scope=shared} is what
 * {@link AccessControlService#sharedScope} resolves (direct, active-org and folder-inherited
 * shares, excluding the caller's own). Slides additionally require VIEW on the illustration.
 * Image URLs point at {@code /s3/download/{fileId}}, which {@code FileAccessService} authorises
 * with the same sharing rules, so a viewer can load exactly the previews listed here.
 *
 * <h3>Endpoints</h3>
 * <ul>
 *   <li>{@code GET /import/v1/illustrations?scope=mine|shared&search&page&size&sort&dir}</li>
 *   <li>{@code GET /import/v1/illustrations/{id}/slides?page&size}</li>
 *   <li>{@code GET /import/v1/graphs?scope=mine|shared&search&datasetId&page&size&sort&dir}</li>
 * </ul>
 */
@RestController
@RequestMapping("/import/v1")
public class ImportPickerController {

    static final int DEFAULT_SIZE = 12;
    static final int MAX_SIZE = 50;
    static final int DEFAULT_SLIDE_SIZE = 6;
    private static final int MAX_SEARCH_LENGTH = 100;
    private static final String S3_DOWNLOAD_BASE = "/api/s3/download/";

    private final SketchRepository sketchRepository;
    private final GraphRepository graphRepository;
    private final SketchMetaRepository sketchMetaRepository;
    private final SketchRenderAssetRepository sketchRenderAssetRepository;
    private final AccessControlService accessControlService;
    private final CurrentOrgResolver currentOrgResolver;
    private final RenditionService renditionService;
    private final RenditionRenderService renditionRenderService;

    public ImportPickerController(SketchRepository sketchRepository,
            GraphRepository graphRepository,
            SketchMetaRepository sketchMetaRepository,
            SketchRenderAssetRepository sketchRenderAssetRepository,
            AccessControlService accessControlService,
            CurrentOrgResolver currentOrgResolver,
            RenditionService renditionService,
            RenditionRenderService renditionRenderService) {
        this.sketchRepository = sketchRepository;
        this.graphRepository = graphRepository;
        this.sketchMetaRepository = sketchMetaRepository;
        this.sketchRenderAssetRepository = sketchRenderAssetRepository;
        this.accessControlService = accessControlService;
        this.currentOrgResolver = currentOrgResolver;
        this.renditionService = renditionService;
        this.renditionRenderService = renditionRenderService;
    }

    // ---- response shapes ---------------------------------------------------------------

    public record OwnerInfo(String name, String email) {
    }

    public record IllustrationItem(String id, String name, String thumbnailUrl, long slideCount, Instant updatedAt,
                                   String permission, OwnerInfo owner) {
    }

    public record SlideItem(String slideId, String name, int index, String status, String imageUrl,
                            Integer width, Integer height) {
    }

    public record GraphItem(String id, String name, String type, String datasetId, String datasetName,
                            String sketchId, String sketchName, String imageUrl, Instant updatedAt,
                            String permission, OwnerInfo owner) {
    }

    // ---- illustrations -----------------------------------------------------------------

    @GetMapping("/illustrations")
    public Page<IllustrationItem> listIllustrations(
            @AuthenticationPrincipal String userId,
            @RequestParam(defaultValue = "mine") String scope,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + DEFAULT_SIZE) int size,
            @RequestParam(defaultValue = "updatedAt") String sort,
            @RequestParam(defaultValue = "desc") String dir) {
        requireUser(userId);
        boolean shared = parseScope(scope);
        Pageable pageable = pageable(page, size, sort, dir, Set.of("updatedAt", "createdAt", "name"), "updatedAt");
        String q = cleanSearch(search);

        Page<Sketch> sketches;
        if (shared) {
            sketches = accessControlService.listSharedIllustrationsWithMe(userId, q, pageable);
        } else {
            String orgId = currentOrgResolver.resolve(userId);
            sketches = orgId == null ? Page.empty(pageable)
                    : sketchRepository.findSketchesPaged(userRef(userId), orgId, q, null, true, true, List.of(3, 4), pageable);
        }

        Map<String, Long> slideCounts = slideCounts(sketches.getContent());
        Map<String, String> firstSlidePreviews = firstSlidePreviews(sketches.getContent());
        return sketches.map(s -> new IllustrationItem(
                s.getId(),
                s.getName(),
                // Prefer the first slide's preview: it is rendered with the slide's uploaded images, whereas the
                // sketch thumbnail is made by the older per-save job, which cannot load them (images show blank).
                firstSlidePreviews.containsKey(s.getId()) ? S3_DOWNLOAD_BASE + firstSlidePreviews.get(s.getId())
                        : s.getThumbnailFile() != null ? S3_DOWNLOAD_BASE + s.getThumbnailFile().getId() : null,
                slideCounts.getOrDefault(s.getId(), 0L),
                toInstant(s.getUpdatedAt()),
                shared ? accessControlService.resolveSketchAccess(s.getId(), userId).name() : AccessLevel.EDIT.name(),
                shared ? owner(s) : null));
    }

    @GetMapping("/illustrations/{id}/slides")
    public Page<SlideItem> listSlides(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + DEFAULT_SLIDE_SIZE) int size) {
        requireUser(userId);
        accessControlService.requireAccess(ResourceType.SKETCH, id, userId, AccessLevel.VIEW);
        Sketch sketch = sketchRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found"));
        if (sketch.getType() == null || sketch.getType() == 3 || sketch.getType() == 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not an illustration");
        }
        renditionService.ensureSlideRows(sketch);
        Pageable pageable = PageRequest.of(Math.max(0, page), clampSize(size));
        Page<SketchRenderAsset> assets = sketchRenderAssetRepository.findBySketch_IdAndKindOrderByPositionAsc(id, RenderAssetKind.SLIDE, pageable);
        // Slides shown without a preview (an illustration saved before previews existed, or a render that
        // failed): ask for them to be rendered in the background. Coalesced, so repeated polling is cheap.
        if (assets.getContent().stream().anyMatch(a -> a.getLowFile() == null)) {
            renditionRenderService.enqueue(id);
        }
        return assets.map(ImportPickerController::toSlideItem);
    }

    // ---- graphs ------------------------------------------------------------------------

    @GetMapping("/graphs")
    public Page<GraphItem> listGraphs(
            @AuthenticationPrincipal String userId,
            @RequestParam(defaultValue = "mine") String scope,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String datasetId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + DEFAULT_SIZE) int size,
            @RequestParam(defaultValue = "updatedAt") String sort,
            @RequestParam(defaultValue = "desc") String dir) {
        requireUser(userId);
        boolean shared = parseScope(scope);
        Pageable pageable = pageable(page, size, sort, dir, Set.of("updatedAt", "createdAt", "name"), "updatedAt");
        String q = cleanSearch(search);
        String like = q == null ? null : "%" + q.toLowerCase(Locale.ROOT) + "%";
        String dataset = datasetId == null || datasetId.isBlank() || "all".equalsIgnoreCase(datasetId) ? null : datasetId;

        Page<Graph> graphs;
        if (shared) {
            AccessControlService.SharedScope sharedScope = accessControlService.sharedScope(userId);
            graphs = sharedScope.isEmpty() ? Page.empty(pageable)
                    : graphRepository.findPickableShared(userId, sharedScope.folderIds(), sharedScope.sketchIds(), dataset, like, pageable);
        } else {
            String orgId = currentOrgResolver.resolve(userId);
            graphs = orgId == null ? Page.empty(pageable)
                    : graphRepository.findPickableMine(userId, orgId, dataset, like, pageable);
        }

        Map<String, Sketch> sketchesById = sketchRepository
                .findAllById(graphs.getContent().stream().map(g -> g.getDataset().getProjectId()).filter(java.util.Objects::nonNull)
                        .collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Sketch::getId, s -> s));
        Map<String, String> permissionBySketch = new HashMap<>();

        return graphs.map(g -> {
            String sketchId = g.getDataset().getProjectId();
            Sketch sketch = sketchId == null ? null : sketchesById.get(sketchId);
            String permission = !shared || sketchId == null ? AccessLevel.EDIT.name()
                    : permissionBySketch.computeIfAbsent(sketchId, sid -> accessControlService.resolveSketchAccess(sid, userId).name());
            return new GraphItem(
                    g.getId(), g.getName(), g.getType(),
                    g.getDataset().getId(), g.getDataset().getName(),
                    sketchId, sketch != null ? sketch.getName() : null,
                    S3_DOWNLOAD_BASE + g.getImageFile().getId(),
                    toInstant(g.getUpdatedAt()),
                    permission,
                    shared && sketch != null ? owner(sketch) : null);
        });
    }

    // ---- helpers -----------------------------------------------------------------------

    static SlideItem toSlideItem(SketchRenderAsset a) {
        return new SlideItem(
                a.getItemId(),
                a.getItemName(),
                a.getPosition() != null ? a.getPosition() : 0,
                a.getStatus().name(),
                a.getLowFile() != null ? S3_DOWNLOAD_BASE + a.getLowFile().getId() : null,
                a.getLowWidth(),
                a.getLowHeight());
    }

    private Map<String, Long> slideCounts(List<Sketch> sketches) {
        if (sketches.isEmpty()) {
            return Map.of();
        }
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : sketchMetaRepository.countSlidesBySketchIds(
                sketches.stream().map(Sketch::getId).collect(Collectors.toList()))) {
            counts.put((String) row[0], (Long) row[1]);
        }
        return counts;
    }

    private Map<String, String> firstSlidePreviews(List<Sketch> sketches) {
        if (sketches.isEmpty()) {
            return Map.of();
        }
        Map<String, String> previews = new HashMap<>();
        for (Object[] row : sketchRenderAssetRepository.findFirstSlidePreviews(
                sketches.stream().map(Sketch::getId).collect(Collectors.toList()))) {
            previews.put((String) row[0], (String) row[1]);
        }
        return previews;
    }

    private static OwnerInfo owner(Sketch s) {
        return new OwnerInfo(s.getOwner().getDisplayName(), s.getOwner().getEmail());
    }

    private static Instant toInstant(java.time.LocalDateTime t) {
        return t == null ? null : t.atZone(ZoneId.systemDefault()).toInstant();
    }

    /** true = shared, false = mine; anything else is a client error rather than silently "mine". */
    private static boolean parseScope(String scope) {
        if ("mine".equalsIgnoreCase(scope)) return false;
        if ("shared".equalsIgnoreCase(scope)) return true;
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "scope must be 'mine' or 'shared'");
    }

    private static String cleanSearch(String search) {
        if (search == null || search.isBlank()) return null;
        String t = search.trim();
        return t.length() > MAX_SEARCH_LENGTH ? t.substring(0, MAX_SEARCH_LENGTH) : t;
    }

    static int clampSize(int size) {
        return size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
    }

    private static Pageable pageable(int page, int size, String sort, String dir, Set<String> allowed, String fallback) {
        String field = allowed.contains(sort) ? sort : fallback;
        Sort.Direction direction = "asc".equalsIgnoreCase(dir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return PageRequest.of(Math.max(0, page), clampSize(size), Sort.by(direction, field));
    }

    private static void requireUser(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
    }

    /** A detached reference carrying only the id -- enough for the owner comparison in findSketchesPaged. */
    private static com.scisketch.render.modal.Users userRef(String userId) {
        com.scisketch.render.modal.Users u = new com.scisketch.render.modal.Users();
        u.setId(userId);
        return u;
    }
}
