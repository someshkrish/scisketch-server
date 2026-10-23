package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchDTO;
import com.scisketch.render.modal.Users;
import com.scisketch.render.modal.SketchMeta;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.modal.Folder;
import com.scisketch.render.repository.CloudExportTargetRepository;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.FolderRepository;
import com.scisketch.render.repository.PublishedSketchRepository;
import com.scisketch.render.repository.SketchMetaRepository;
import com.scisketch.render.repository.SketchRenderAssetRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.RenditionRenderService;
import com.scisketch.render.service.RenditionService;
import com.scisketch.render.service.RevisionService;
import com.scisketch.render.service.SceneGraphImageInliner;
import com.scisketch.render.service.SketchContent;
import com.scisketch.render.service.SketchFileRefService;
import com.scisketch.render.service.ThumbnailRenderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/sketch/v1")
public class SketchController {

    private static final Logger LOGGER = Logger.getLogger(SketchController.class.getName());

    private static final String S3_DOWNLOAD_BASE = "/api/s3/download/";

    private final SketchRepository sketchRepository;
    private final UsersRepository usersRepository;
    private final ExportJobRepository exportJobRepository;
    private final CloudExportTargetRepository cloudExportTargetRepository;
    private final FolderRepository folderRepository;
    private final GraphRepository graphRepository;
    private final SketchMetaRepository sketchMetaRepository;
    private final PublishedSketchRepository publishedSketchRepository;
    private final SketchRenderAssetRepository sketchRenderAssetRepository;
    private final FileService fileService;
    private final SketchContent sketchContent;
    private final RevisionService revisionService;
    private final SketchFileRefService sketchFileRefService;
    private final RenditionService renditionService;
    private final RenditionRenderService renditionRenderService;
    private final SceneGraphImageInliner imageInliner;
    private final ThumbnailRenderService thumbnailRenderService;
    private final AccessControlService accessControlService;
    private final CurrentOrgResolver currentOrgResolver;
    private final String bucket;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SketchController(SketchRepository sketchRepository,
                            UsersRepository usersRepository,
                            ExportJobRepository exportJobRepository,
                            CloudExportTargetRepository cloudExportTargetRepository,
                            FolderRepository folderRepository,
                            GraphRepository graphRepository,
                            SketchMetaRepository sketchMetaRepository,
                            PublishedSketchRepository publishedSketchRepository,
                            SketchRenderAssetRepository sketchRenderAssetRepository,
                            FileService fileService,
                            SketchContent sketchContent,
                            RevisionService revisionService,
                            SketchFileRefService sketchFileRefService,
                            RenditionService renditionService,
                            RenditionRenderService renditionRenderService,
                            SceneGraphImageInliner imageInliner,
                            ThumbnailRenderService thumbnailRenderService,
                            AccessControlService accessControlService,
                            CurrentOrgResolver currentOrgResolver,
                            @Value("${s3.bucket:protein-assets}") String bucket) {
        this.sketchRepository = sketchRepository;
        this.usersRepository = usersRepository;
        this.exportJobRepository = exportJobRepository;
        this.cloudExportTargetRepository = cloudExportTargetRepository;
        this.folderRepository = folderRepository;
        this.graphRepository = graphRepository;
        this.sketchMetaRepository = sketchMetaRepository;
        this.publishedSketchRepository = publishedSketchRepository;
        this.sketchRenderAssetRepository = sketchRenderAssetRepository;
        this.fileService = fileService;
        this.sketchContent = sketchContent;
        this.revisionService = revisionService;
        this.sketchFileRefService = sketchFileRefService;
        this.renditionService = renditionService;
        this.renditionRenderService = renditionRenderService;
        this.imageInliner = imageInliner;
        this.thumbnailRenderService = thumbnailRenderService;
        this.accessControlService = accessControlService;
        this.currentOrgResolver = currentOrgResolver;
        this.bucket = bucket;
    }

    @TokenScope("sketch:read")
    @GetMapping("/list")
    public ResponseEntity<?> listSketches(
            @AuthenticationPrincipal String userId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(defaultValue = "updatedAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String folderId) {
        try {
            Users user = resolveUser(userId);

            // Validate and sanitize sortBy
            String sortField = "updatedAt";
            if ("createdAt".equalsIgnoreCase(sortBy) || "name".equalsIgnoreCase(sortBy)) {
                sortField = sortBy;
            }

            Sort.Direction direction = Sort.Direction.DESC;
            if ("asc".equalsIgnoreCase(sortDir)) {
                direction = Sort.Direction.ASC;
            }

            Sort sort = Sort.by(direction, sortField);
            Pageable pageable = PageRequest.of(page, size, sort);

            boolean filterTypes = false;
            boolean excludeTypes = false;
            List<Integer> types = null;

            if (category != null && !category.isBlank()) {
                filterTypes = true;
                if ("illustration".equalsIgnoreCase(category)) {
                    excludeTypes = true;
                    types = List.of(3, 4); // illustration is anything other than 3 and 4
                } else if ("poster".equalsIgnoreCase(category)) {
                    excludeTypes = false;
                    types = List.of(3);
                } else if ("graph".equalsIgnoreCase(category)) {
                    excludeTypes = false;
                    types = List.of(4);
                } else {
                    filterTypes = false;
                }
            }

            // A folder can be browsed by anyone with share-based access to it, not just
            // its owner (needed for a share link or the "Shared files" view to actually
            // open a shared folder) -- requireAccess also covers the owner case (they
            // always resolve to EDIT), so this replaces the owner-only path entirely
            // rather than branching on top of it.
            Page<Sketch> sketchPage;
            if (folderId != null && !folderId.isBlank()) {
                accessControlService.requireAccess(ResourceType.FOLDER, folderId, user.getId(), AccessLevel.VIEW);
                sketchPage = sketchRepository.findSketchesInFolderPaged(
                        folderId, search, filterTypes, excludeTypes, types, pageable);
            } else {
                // "My files" is scoped to the active workspace -- a sketch created while
                // acting as a different org doesn't show up here until you switch back.
                String orgId = currentOrgResolver.resolve(userId);
                if (orgId == null) {
                    sketchPage = Page.empty(pageable);
                } else {
                    sketchPage = sketchRepository.findSketchesPaged(
                            user, orgId, search, null, filterTypes, excludeTypes, types, pageable);
                }
            }

            Page<SketchDTO> dtoPage = sketchPage.map(s -> {
                long graphCount = graphRepository.countByDatasetProjectId(s.getId());
                return SketchDTO.from(s, S3_DOWNLOAD_BASE, graphCount);
            });
            return ResponseEntity.ok(dtoPage);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to list sketches: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/create")
    public ResponseEntity<?> createSketch(
            @AuthenticationPrincipal String userId,
            @RequestBody Map<String, Object> body) {
        try {
            Users user = resolveUser(userId);

            String name = (String) body.getOrDefault("name", "Untitled Sketch");
            Integer type = (Integer) body.getOrDefault("type", 1); // Default to Illustration

            Sketch sketch = new Sketch();
            sketch.setOwner(user);
            sketch.setOrg(currentOrgResolver.resolveOrgEntity(userId));
            sketch.setName(name);
            sketch.setType(type);

            sketch = sketchRepository.save(sketch);

            String s3Key = buildS3Key(userId, sketch.getId());

            byte[] initialContent;
            if (type == 3) {
                // Poster initialization
                initialContent = generateInitialPosterJson(sketch, user);
            } else {
                // Minimal empty scene graph for others
                initialContent = "{}".getBytes(StandardCharsets.UTF_8);
            }

            sketch.setFile(fileService.upload(bucket, s3Key, initialContent, "application/json", user, FileCategory.SKETCH));

            sketch = sketchRepository.save(sketch);
            return ResponseEntity.ok(SketchDTO.from(sketch, S3_DOWNLOAD_BASE, 0L));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to create sketch: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private byte[] generateInitialPosterJson(Sketch sketch, Users user) throws Exception {
        String nowIso = sketch.getCreatedAt().format(DateTimeFormatter.ISO_DATE_TIME);
        
        Map<String, Object> posterData = new HashMap<>();
        posterData.put("id", sketch.getId());
        posterData.put("name", sketch.getName());
        posterData.put("version", "2.0");
        posterData.put("colour", "#FFFFFF");
        posterData.put("width", 800);
        posterData.put("height", 600);
        
        Map<String, String> metadata = new HashMap<>();
        metadata.put("createdAt", nowIso);
        metadata.put("modifiedAt", nowIso);
        metadata.put("createdBy", user.getId());
        metadata.put("version", "2.0");
        
        posterData.put("metadata", metadata);
        
        return objectMapper.writeValueAsBytes(posterData);
    }

    @PutMapping(value = "/{id}/scenegraph", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> syncSceneGraph(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestParam(required = false) String name,
            @RequestBody String sceneGraphJson) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketchForAccess(id, userId, AccessLevel.EDIT);

            if (name != null && !name.isBlank()) {
                sketch.setName(name.trim());
            }

            // The scene graph itself lives in the file store, so without this no Sketch field changes on a plain
            // save, Hibernate sees nothing dirty and @PreUpdate never fires: updatedAt would stay at the last
            // rename or thumbnail. The client's restore gate and the list sort both read it as "last saved".
            sketch.setUpdatedAt(java.time.LocalDateTime.now());

            byte[] data = sceneGraphJson.getBytes(StandardCharsets.UTF_8);
            if (sketch.getFile() == null) {
                sketch.setFile(fileService.upload(bucket, buildS3Key(userId, id), data, "application/json", user, FileCategory.SKETCH));
            } else {
                fileService.update(sketch.getFile().getId(), data, "application/json");
            }

            sketchRepository.save(sketch);

            // Parse the scene graph ONCE and reuse it for the three consumers below (slide
            // metadata, file references, thumbnail). It used to be parsed separately for
            // each; on a large poster, once a minute, that is wasted work. A parse failure
            // is non-fatal for the save itself -- the bytes are already stored above -- and
            // just skips the derived data until the next save.
            Map<String, Object> parsedSceneGraph = null;
            try {
                parsedSceneGraph = objectMapper.readValue(sceneGraphJson, Map.class);
            } catch (Exception e) {
                LOGGER.warning("Could not parse scene graph for derived data on sketch " + id + ": " + e.getMessage());
            }

            // Extract slides metadata and update sketchmeta table
            if (parsedSceneGraph != null && sketch.getType() == 1) {
                try {
                    Map<String, Object> sceneGraph = parsedSceneGraph;
                    if (sceneGraph.containsKey("layers") && sceneGraph.get("layers") instanceof List) {
                        List<?> list = (List<?>) sceneGraph.get("layers");
                        sketchMetaRepository.deleteBySketchId(id);
                        for (int i = 0; i < list.size(); i++) {
                            Object obj = list.get(i);
                            if (obj instanceof Map) {
                                Map<?, ?> map = (Map<?, ?>) obj;
                                String slideId = map.get("id") != null ? String.valueOf(map.get("id")) : "slide-" + i;
                                String slideName = map.get("title") != null && !String.valueOf(map.get("title")).isBlank()
                                        ? String.valueOf(map.get("title")) : "Slide " + (i + 1);
                                
                                SketchMeta sm = new SketchMeta();
                                sm.setSketch(sketch);
                                sm.setSlideId(slideId);
                                sm.setSlideName(slideName);
                                sketchMetaRepository.save(sm);
                            }
                        }
                    }
                } catch (Exception e) {
                    LOGGER.warning("Could not extract slide metadata: " + e.getMessage());
                }
            }

            // Keep one render-asset row per slide (name, order, content hash) so the picker can
            // list slides without opening the scene graph. Rows only; previews are rendered by
            // the platform job in a later step. Illustrations only, and never fails the save.
            if (parsedSceneGraph != null && sketch.getType() == 1) {
                try {
                    RenditionService.SlideSyncResult slides = renditionService.syncSlides(sketch, parsedSceneGraph);
                    if (slides.created() > 0 || slides.updated() > 0 || slides.removed() > 0) {
                        LOGGER.info("Slide render assets for sketch " + id + ": +" + slides.created() + " ~" + slides.updated()
                                + " -" + slides.removed() + " pending " + slides.pendingSlideIds().size());
                    }
                    // Render the previews of new/changed slides in the background (coalesced per sketch).
                    if (!slides.pendingSlideIds().isEmpty()) {
                        renditionRenderService.enqueue(id);
                    }
                } catch (Exception e) {
                    LOGGER.warning("Could not update slide render assets for sketch " + id + ": " + e.getMessage());
                }
            }

            // Record which stored files this scene graph points at, so people the sketch is
            // shared with can load its images (FileAccessService). Runs for every sketch type
            // and never fails the save: a stale reference list only means an image may be
            // unreadable to a viewer until the next save rebuilds it.
            if (parsedSceneGraph != null) {
                try {
                    Object finalDocument = revisionService.finalDocument(id);
                    SketchFileRefService.SyncResult refs = finalDocument == null
                            ? sketchFileRefService.syncRefs(id, userId, parsedSceneGraph)
                            : sketchFileRefService.syncRefs(id, userId, List.of(parsedSceneGraph, finalDocument));
                    if (refs.added() > 0 || refs.removed() > 0 || refs.skipped() > 0) {
                        LOGGER.info("File refs for sketch " + id + ": +" + refs.added() + " -" + refs.removed()
                                + " skipped " + refs.skipped() + " of " + refs.total() + " candidates");
                    }
                } catch (Exception e) {
                    LOGGER.warning("Could not update file references for sketch " + id + ": " + e.getMessage());
                }
            }

            // Asynchronously trigger thumbnail render in background
            if (parsedSceneGraph != null) {
                try {
                    // The thumbnail renderer is unauthenticated and cannot load /s3/download image references, so an
                    // illustration's uploaded images (an imported graph, a picture) came out blank. Send only the first
                    // slide (all the thumbnail shows) with its images inlined as the saving user. Posters are left as before.
                    Map<String, Object> thumbnailGraph = parsedSceneGraph;
                    if (sketch.getType() == 1 && parsedSceneGraph.get("layers") instanceof List<?> layers && !layers.isEmpty()) {
                        thumbnailGraph = new HashMap<>(parsedSceneGraph);
                        thumbnailGraph.put("layers", new java.util.ArrayList<>(List.of(layers.get(0))));
                        imageInliner.inline(thumbnailGraph, userId);
                    }
                    thumbnailRenderService.renderThumbnailAsync(userId, id, thumbnailGraph);
                } catch (Exception e) {
                    LOGGER.warning("Could not trigger async thumbnail render: " + e.getMessage());
                }
            }

            return ResponseEntity.ok(Map.of("synced", true, "fileId", sketch.getFile().getId()));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to sync scene graph for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @TokenScope("sketch:read")
    @GetMapping("/{id}/scenegraph")
    public ResponseEntity<?> getSceneGraph(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Sketch sketch = resolveSketchForAccess(id, userId, AccessLevel.VIEW);

            FileAsset document = sketchContent.forReader(sketch, userId).orElse(null);
            if (document == null) {
                return ResponseEntity.ok()
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{}");
            }

            InputStream stream = fileService.download(document.getId());
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "inline; filename=\"scenegraph.json\"")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new InputStreamResource(stream));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to fetch scene graph for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping(value = "/{id}/thumbnail", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadThumbnail(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestParam("file") MultipartFile file) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketchForAccess(id, userId, AccessLevel.EDIT);

            String thumbKey = "sketches/" + userId + "/" + id + "/thumbnail.png";
            byte[] data = file.getBytes();
            FileAsset thumbnailFile = sketch.getThumbnailFile() == null
                    ? fileService.upload(bucket, thumbKey, data, "image/png", user, FileCategory.SKETCH)
                    : fileService.update(sketch.getThumbnailFile().getId(), data, "image/png");

            sketch.setThumbnailFile(thumbnailFile);
            sketchRepository.save(sketch);

            return ResponseEntity.ok(Map.of(
                    "thumbnailFileId", thumbnailFile.getId(),
                    "thumbnailUrl", S3_DOWNLOAD_BASE + thumbnailFile.getId()
            ));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to upload thumbnail for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Deletion order matters and is the whole point of this method's shape.
     *
     * Four tables reference a sketch (export_jobs, sketch_meta, published_sketches,
     * user_published_sketches_mapping) and the sketch itself references two file rows
     * (file_id, thumbnail_file_id). The previous implementation deleted the files
     * *first*, while sketches still pointed at them, so every delete failed on
     * constraint fk8cx3yrqwe4ux0pvxw1mod2e58 and the caller got a 500. It also never
     * cleared sketch_meta, which would have been the next failure once the first was
     * fixed.
     *
     * Correct order: rows that reference the sketch, then the sketch (which is what
     * releases the file references), then the files.
     */
    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<?> deleteSketch(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(id, user);

            // A published template is shared content with its own view/download history.
            // Refuse with something actionable rather than silently destroying it as a
            // side effect of the author tidying up their own files.
            if (!publishedSketchRepository.findBySketchId(id).isEmpty()) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "error", "This sketch is published as a template. Unpublish it first, then delete."));
            }

            // Capture these before the sketch row goes -- afterwards the references are gone.
            String fileId = sketch.getFile() != null ? sketch.getFile().getId() : null;
            String thumbnailFileId = sketch.getThumbnailFile() != null ? sketch.getThumbnailFile().getId() : null;
            // sketch_render_assets rows cascade-delete with the sketch (DB level), but the preview
            // files they point at do not -- capture their ids now, delete the files after step 2.
            List<String> previewFileIds = sketchRenderAssetRepository.findLowFileIdsBySketchId(id);
            // Same for revision snapshots (any user's): the rows cascade, the files do not.
            List<String> revisionFileIds = revisionService.snapshotFileIds(id);
            // sketch_file_refs rows also cascade-delete with the sketch; nothing to do for them here.

            // 1. Rows pointing at the sketch.
            exportJobRepository.deleteBySketch(sketch);
            cloudExportTargetRepository.deleteBySketch(sketch);
            sketchMetaRepository.deleteBySketchId(id);

            // 2. The sketch itself -- this is what releases file_id / thumbnail_file_id.
            //    flush() so the DELETE actually reaches the database before we touch files;
            //    without it JPA can still be holding the statement and the FK is live.
            sketchRepository.delete(sketch);
            sketchRepository.flush();

            // 3. Now the file rows are unreferenced and safe to remove (drops S3 objects too).
            fileService.delete(fileId);
            fileService.delete(thumbnailFileId);
            for (String previewFileId : previewFileIds) {
                fileService.delete(previewFileId);
            }
            for (String revisionFileId : revisionFileIds) {
                fileService.delete(revisionFileId);
            }

            return ResponseEntity.ok(Map.of("message", "Sketch deleted successfully", "id", id));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete sketch " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping(value = "/{id}/rename", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> renameSketch(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, String> body) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(id, user);

            String newName = body.get("name");
            if (newName == null || newName.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Name is required"));
            }

            sketch.setName(newName.trim());
            sketchRepository.save(sketch);

            long graphCount = graphRepository.countByDatasetProjectId(sketch.getId());
            return ResponseEntity.ok(SketchDTO.from(sketch, S3_DOWNLOAD_BASE, graphCount));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to rename sketch " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PutMapping("/{id}/move")
    public ResponseEntity<?> moveSketch(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, String> body) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(id, user);

            String folderId = body.get("folderId");
            if (folderId == null || folderId.isBlank()) {
                sketch.setFolder(null);
            } else {
                Folder folder = folderRepository.findById(folderId)
                        .filter(f -> f.getOwner().getId().equals(user.getId()))
                        .orElseThrow(() -> new ResponseStatusException(
                                org.springframework.http.HttpStatus.NOT_FOUND,
                                "Folder not found or access denied"));
                sketch.setFolder(folder);
            }

            sketch = sketchRepository.save(sketch);
            long graphCount = graphRepository.countByDatasetProjectId(sketch.getId());
            return ResponseEntity.ok(SketchDTO.from(sketch, S3_DOWNLOAD_BASE, graphCount));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to move sketch " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @TokenScope("sketch:read")
    @GetMapping("/{id}/meta")
    public ResponseEntity<?> getSketchMeta(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Sketch sketch = resolveSketchForAccess(id, userId, AccessLevel.VIEW);

            List<SketchMeta> metas = sketchMetaRepository.findBySketchId(id);

            // Mock default if empty and it's an illustration
            if (metas.isEmpty() && sketch.getType() == 1) {
                Map<String, Object> mockSlide = Map.of("slideId", "slide-default", "slideName", "Slide 1");
                return ResponseEntity.ok(Map.of(
                    "slidesCount", 1,
                    "slides", List.of(mockSlide)
                ));
            }

            List<Map<String, String>> slides = metas.stream().map(sm -> Map.of(
                    "slideId", sm.getSlideId(),
                    "slideName", sm.getSlideName()
            )).toList();

            return ResponseEntity.ok(Map.of(
                    "slidesCount", slides.size(),
                    "slides", slides
            ));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to get sketch metadata for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /** Backs the "Shared files" sidebar view -- sketches shared with the caller
     * directly, via an org, or inherited from a shared folder, excluding anything
     * they own themselves. See AccessControlService.listSharedWithMe. */
    @TokenScope("sketch:read")
    @GetMapping("/shared-with-me")
    public ResponseEntity<?> listSharedWithMe(
            @AuthenticationPrincipal String userId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(required = false) String search) {
        try {
            Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "updatedAt"));
            Page<Sketch> sketchPage = accessControlService.listSharedWithMe(userId, search, pageable);
            Page<Map<String, Object>> dtoPage = sketchPage.map(s -> {
                long graphCount = graphRepository.countByDatasetProjectId(s.getId());
                SketchDTO base = SketchDTO.from(s, S3_DOWNLOAD_BASE, graphCount);
                AccessLevel level = accessControlService.resolveSketchAccess(s.getId(), userId);
                Map<String, Object> dto = new HashMap<>();
                dto.put("id", base.id());
                dto.put("name", base.name());
                dto.put("description", base.description());
                dto.put("fileId", base.fileId());
                dto.put("thumbnailUrl", base.thumbnailUrl());
                dto.put("sceneGraphUrl", base.sceneGraphUrl());
                dto.put("type", base.type());
                dto.put("createdAt", base.createdAt());
                dto.put("updatedAt", base.updatedAt());
                dto.put("folderId", base.folderId());
                dto.put("graphCount", base.graphCount());
                dto.put("permission", level.name());
                dto.put("owner", Map.of("name", s.getOwner().getDisplayName(), "email", s.getOwner().getEmail()));
                return dto;
            });
            return ResponseEntity.ok(dtoPage);
        } catch (Exception e) {
            LOGGER.severe("Failed to list shared-with-me sketches: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /** Single-sketch fetch, access-checked (not owner-only) -- used by the share-link
     * redirect page to learn a resolved sketch's {@code type} (it decides which editor
     * route to land on) without needing the owner-gated list/meta endpoints. */
    @TokenScope("sketch:read")
    @GetMapping("/{id}")
    public ResponseEntity<?> getSketch(@AuthenticationPrincipal String userId, @PathVariable String id) {
        try {
            Sketch sketch = resolveSketchForAccess(id, userId, AccessLevel.VIEW);
            long graphCount = graphRepository.countByDatasetProjectId(id);
            SketchDTO base = SketchDTO.from(sketch, S3_DOWNLOAD_BASE, graphCount);
            boolean isOwner = sketch.getOwner().getId().equals(userId);
            AccessLevel level = isOwner ? AccessLevel.EDIT : accessControlService.resolveSketchAccess(id, userId);
            Map<String, Object> dto = new HashMap<>();
            dto.put("id", base.id());
            dto.put("name", base.name());
            dto.put("description", base.description());
            dto.put("fileId", base.fileId());
            dto.put("thumbnailUrl", base.thumbnailUrl());
            dto.put("sceneGraphUrl", base.sceneGraphUrl());
            dto.put("type", base.type());
            dto.put("createdAt", base.createdAt());
            dto.put("updatedAt", base.updatedAt());
            dto.put("folderId", base.folderId());
            dto.put("graphCount", base.graphCount());
            dto.put("permission", level.name());
            dto.put("isOwner", isOwner);
            return ResponseEntity.ok(dto);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to fetch sketch " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private Sketch resolveSketch(String id, Users owner) {
        return sketchRepository.findById(id)
                .filter(s -> s.getOwner().getId().equals(owner.getId()))
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND,
                        "Sketch not found or access denied"));
    }

    /** Read/write path for a sketch that isn't gated by ownership -- a share (direct or
     * folder-inherited) at {@code minLevel} or higher is enough. Used by the endpoints
     * that actually view/edit a sketch's content (scenegraph, meta, thumbnail); rename/
     * delete/move stay on the owner-only {@link #resolveSketch} above, deliberately --
     * those are organizational actions, not "editing," and remain the owner's alone. */
    private Sketch resolveSketchForAccess(String id, String userId, AccessLevel minLevel) {
        accessControlService.requireAccess(ResourceType.SKETCH, id, userId, minLevel);
        return sketchRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Sketch not found"));
    }

    private static String buildS3Key(String userId, String sketchId) {
        return "sketches/" + userId + "/" + sketchId + "/scenegraph.json";
    }
}
