package com.scisketch.render.controller.v1;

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
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.FolderRepository;
import com.scisketch.render.repository.PublishedSketchRepository;
import com.scisketch.render.repository.SketchMetaRepository;
import com.scisketch.render.service.FileService;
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
    private final FolderRepository folderRepository;
    private final GraphRepository graphRepository;
    private final SketchMetaRepository sketchMetaRepository;
    private final PublishedSketchRepository publishedSketchRepository;
    private final FileService fileService;
    private final ThumbnailRenderService thumbnailRenderService;
    private final String bucket;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SketchController(SketchRepository sketchRepository,
                            UsersRepository usersRepository,
                            ExportJobRepository exportJobRepository,
                            FolderRepository folderRepository,
                            GraphRepository graphRepository,
                            SketchMetaRepository sketchMetaRepository,
                            PublishedSketchRepository publishedSketchRepository,
                            FileService fileService,
                            ThumbnailRenderService thumbnailRenderService,
                            @Value("${s3.bucket:protein-assets}") String bucket) {
        this.sketchRepository = sketchRepository;
        this.usersRepository = usersRepository;
        this.exportJobRepository = exportJobRepository;
        this.folderRepository = folderRepository;
        this.graphRepository = graphRepository;
        this.sketchMetaRepository = sketchMetaRepository;
        this.publishedSketchRepository = publishedSketchRepository;
        this.fileService = fileService;
        this.thumbnailRenderService = thumbnailRenderService;
        this.bucket = bucket;
    }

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

            Page<Sketch> sketchPage = sketchRepository.findSketchesPaged(
                    user, search, folderId, filterTypes, excludeTypes, types, pageable
            );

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
            Sketch sketch = resolveSketch(id, user);

            if (name != null && !name.isBlank()) {
                sketch.setName(name.trim());
            }

            byte[] data = sceneGraphJson.getBytes(StandardCharsets.UTF_8);
            if (sketch.getFile() == null) {
                sketch.setFile(fileService.upload(bucket, buildS3Key(userId, id), data, "application/json", user, FileCategory.SKETCH));
            } else {
                fileService.update(sketch.getFile().getId(), data, "application/json");
            }

            sketchRepository.save(sketch);

            // Extract slides metadata and update sketchmeta table
            if (sketch.getType() == 1) {
                try {
                    Map<String, Object> sceneGraph = objectMapper.readValue(sceneGraphJson, Map.class);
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

            // Asynchronously trigger thumbnail render in background
            try {
                Map<String, Object> sceneGraph = objectMapper.readValue(sceneGraphJson, Map.class);
                thumbnailRenderService.renderThumbnailAsync(userId, id, sceneGraph);
            } catch (Exception e) {
                LOGGER.warning("Could not trigger async thumbnail render: " + e.getMessage());
            }

            return ResponseEntity.ok(Map.of("synced", true, "fileId", sketch.getFile().getId()));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to sync scene graph for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{id}/scenegraph")
    public ResponseEntity<?> getSceneGraph(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(id, user);

            if (sketch.getFile() == null) {
                return ResponseEntity.ok()
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{}");
            }

            InputStream stream = fileService.download(sketch.getFile().getId());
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
            Sketch sketch = resolveSketch(id, user);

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

            // 1. Rows pointing at the sketch.
            exportJobRepository.deleteBySketch(sketch);
            sketchMetaRepository.deleteBySketchId(id);

            // 2. The sketch itself -- this is what releases file_id / thumbnail_file_id.
            //    flush() so the DELETE actually reaches the database before we touch files;
            //    without it JPA can still be holding the statement and the FK is live.
            sketchRepository.delete(sketch);
            sketchRepository.flush();

            // 3. Now the file rows are unreferenced and safe to remove (drops S3 objects too).
            fileService.delete(fileId);
            fileService.delete(thumbnailFileId);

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

    @GetMapping("/{id}/meta")
    public ResponseEntity<?> getSketchMeta(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(id, user);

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

    private static String buildS3Key(String userId, String sketchId) {
        return "sketches/" + userId + "/" + sketchId + "/scenegraph.json";
    }
}
