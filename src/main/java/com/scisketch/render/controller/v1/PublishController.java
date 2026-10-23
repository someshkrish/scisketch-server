package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.filter.access.GuestAccessible;
import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.modal.*;
import com.scisketch.render.repository.*;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.SketchContent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import com.scisketch.render.service.ThumbnailRenderService;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.logging.Logger;

@RestController
@RequestMapping("/sketch/v1")
public class PublishController {

    private static final Logger LOGGER = Logger.getLogger(PublishController.class.getName());
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final SketchRepository sketchRepository;
    private final UsersRepository usersRepository;
    private final PublishedSketchRepository publishedSketchRepository;
    private final PublishedSketchMetaRepository publishedSketchMetaRepository;
    private final PublishedSketchMetricsRepository publishedSketchMetricsRepository;
    private final UserToPublishedSketchesMappingRepository userToPublishedSketchesMappingRepository;
    private final FileService fileService;
    private final SketchContent sketchContent;
    private final ThumbnailRenderService thumbnailRenderService;
    private final CurrentOrgResolver currentOrgResolver;
    private final String bucket;

    public PublishController(
            SketchRepository sketchRepository,
            UsersRepository usersRepository,
            PublishedSketchRepository publishedSketchRepository,
            PublishedSketchMetaRepository publishedSketchMetaRepository,
            PublishedSketchMetricsRepository publishedSketchMetricsRepository,
            UserToPublishedSketchesMappingRepository userToPublishedSketchesMappingRepository,
            FileService fileService,
            SketchContent sketchContent,
            ThumbnailRenderService thumbnailRenderService,
            CurrentOrgResolver currentOrgResolver,
            @Value("${s3.bucket:protein-assets}") String bucket) {
        this.sketchRepository = sketchRepository;
        this.usersRepository = usersRepository;
        this.publishedSketchRepository = publishedSketchRepository;
        this.publishedSketchMetaRepository = publishedSketchMetaRepository;
        this.publishedSketchMetricsRepository = publishedSketchMetricsRepository;
        this.userToPublishedSketchesMappingRepository = userToPublishedSketchesMappingRepository;
        this.fileService = fileService;
        this.sketchContent = sketchContent;
        this.thumbnailRenderService = thumbnailRenderService;
        this.currentOrgResolver = currentOrgResolver;
        this.bucket = bucket;
    }

    /**
     * Retrieves any publication history for a specific sketchId.
     */
    @GetMapping("/{sketchId}/publications")
    public ResponseEntity<?> getPublications(
            @AuthenticationPrincipal String userId,
            @PathVariable String sketchId) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(sketchId, user);

            List<PublishedSketch> publications = publishedSketchRepository.findBySketchId(sketch.getId());
            boolean isPublished = !publications.isEmpty();

            List<Map<String, Object>> pubList = new ArrayList<>();
            for (PublishedSketch ps : publications) {
                Map<String, Object> map = new HashMap<>();
                map.put("publishedSketchId", ps.getId());
                map.put("name", ps.getName());
                map.put("publishedAt", ps.getCreatedAt().toString());

                Optional<PublishedSketchMeta> metaOpt = publishedSketchMetaRepository.findByPublishedSketchId(ps.getId());
                if (metaOpt.isPresent()) {
                    PublishedSketchMeta meta = metaOpt.get();
                    map.put("description", meta.getDescription());
                    map.put("acknowledgements", meta.getAcknowledgements());
                    map.put("references", meta.getReferencesText());
                } else {
                    map.put("description", null);
                    map.put("acknowledgements", null);
                    map.put("references", null);
                }
                pubList.add(map);
            }

            Map<String, Object> response = new HashMap<>();
            response.put("isPublished", isPublished);
            response.put("publications", pubList);

            return ResponseEntity.ok(response);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Error retrieving publications for sketch " + sketchId + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Lists published templates with filtering, search, sorting, and pagination.
     */
    @GuestAccessible
    @TokenScope("library:read")
    @GetMapping("/published")
    public ResponseEntity<?> listPublishedTemplates(
            @RequestParam(required = false) Integer type,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "newest") String sortBy,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size) {
        try {
            // Setup sorting options
            Sort sort = Sort.by("createdAt").descending();
            if ("popular".equalsIgnoreCase(sortBy)) {
                sort = Sort.by("metrics.viewCount").descending();
            } else if ("downloads".equalsIgnoreCase(sortBy)) {
                sort = Sort.by("metrics.usageCount").descending();
            } else if ("name".equalsIgnoreCase(sortBy)) {
                sort = Sort.by("name").ascending();
            }

            Pageable pageable = PageRequest.of(page, size, sort);
            
            // Clean empty parameters
            String searchFilter = (search != null && !search.trim().isEmpty()) ? "%" + search.trim().toLowerCase() + "%" : null;
            String categoryFilter = (category != null && !category.trim().isEmpty() && !"all".equalsIgnoreCase(category)) ? category.trim() : null;

            Page<PublishedSketch> resultPage = publishedSketchRepository.searchTemplates(type, categoryFilter, searchFilter, pageable);
            
            List<Map<String, Object>> cards = new ArrayList<>();
            for (PublishedSketch ps : resultPage.getContent()) {
                Map<String, Object> card = new HashMap<>();
                card.put("id", ps.getId());
                card.put("title", ps.getName());
                if (ps.getType() != null && ps.getType() == 3) {
                    card.put("layout", ps.getCategory() != null ? ps.getCategory() : "Landscape");
                    card.put("category", "Scientific Poster");
                } else {
                    card.put("category", ps.getCategory() != null ? ps.getCategory() : "");
                }
                card.put("type", ps.getType());
                
                // Load metrics
                PublishedSketchMetrics metrics = ps.getMetrics();
                int views = metrics != null ? metrics.getViewCount() : 0;
                int downloads = metrics != null ? metrics.getUsageCount() : 0;
                
                // Format stats (like K format)
                card.put("views", formatStat(views));
                card.put("downloads", formatStat(downloads));

                // Load description from meta
                PublishedSketchMeta meta = ps.getMeta();
                card.put("description", meta != null ? meta.getDescription() : "");

                // Set thumbnail S3 download URL
                if (ps.getThumbnailFile() != null) {
                    card.put("thumbnail", "/api/s3/download/" + ps.getThumbnailFile().getId());
                } else {
                    card.put("thumbnail", null);
                }

                if (ps.getDemoFile() != null) {
                    card.put("demoUrl", "/api/s3/download/" + ps.getDemoFile().getId());
                } else {
                    card.put("demoUrl", card.get("thumbnail"));
                }

                // Resolve publisher/author mapping details
                List<UserToPublishedSketchesMapping> mappings = userToPublishedSketchesMappingRepository.findByPublishedSketchId(ps.getId());
                if (!mappings.isEmpty()) {
                    Users creator = mappings.get(0).getUser();
                    card.put("author", Map.of(
                            "name", creator.getDisplayName() != null ? creator.getDisplayName() : "Anonymous",
                            "avatar", creator.getProfileImageUrl() != null ? creator.getProfileImageUrl() : "/vite.svg",
                            // No verification process exists yet; see CreatorController.
                            "verified", false
                    ));
                } else {
                    card.put("author", Map.of(
                            "name", "Anonymous",
                            "avatar", "/vite.svg",
                            "verified", false
                    ));
                }

                cards.add(card);
            }

            Map<String, Object> response = new HashMap<>();
            response.put("content", cards);
            response.put("totalElements", resultPage.getTotalElements());
            response.put("totalPages", resultPage.getTotalPages());
            response.put("number", resultPage.getNumber());
            response.put("size", resultPage.getSize());

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            LOGGER.severe("Failed to list published templates: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private String formatStat(int val) {
        if (val >= 1000) {
            return String.format(Locale.US, "%.1fK", val / 1000.0);
        }
        return String.valueOf(val);
    }

    /**
     * Retrieves list of predefined illustration categories.
     */
    @GuestAccessible
    @TokenScope("library:read")
    @GetMapping("/published/categories")
    public ResponseEntity<?> getPredefinedCategories() {
        List<String> categories = List.of(
            "Anatomy & Clinical",
            "AI & Drug Discovery",
            "Top Disease Mechanisms",
            "Cancer",
            "Cell Biology",
            "Microbiology",
            "Genetics",
            "Immunology",
            "Chemistry & Biochem",
            "Lab Equipment",
            "Plant Biology",
            "General Science"
        );
        return ResponseEntity.ok(categories);
    }

    /**
     * Publishes or republishes a sketch as a scientific template.
     */
    @PostMapping("/publish")
    public ResponseEntity<?> publishSketch(
            @AuthenticationPrincipal String userId,
            @RequestBody PublishRequest request) {
        try {
            Users user = resolveUser(userId);
            Sketch sketch = resolveSketch(request.getSketchId(), user);

            // With a final revision, THAT is what gets published, so the slide the user picked has to be in it.
            // Checked before anything is written; the picker lists the working document's slides.
            if (sketch.getType() == 1 && request.getSlideId() != null && !request.getSlideId().isBlank()
                    && sketchContent.finalRevision(sketch).isPresent()
                    && !finalHasSlide(sketch, request.getSlideId())) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                        "error", "That slide isn't in the final revision, which is what gets published. Pick another slide, or change the final revision.",
                        "code", "SLIDE_NOT_IN_FINAL"));
            }

            String publishedId = request.getExistingPublishedSketchId();
            boolean isRepublish = "republish".equalsIgnoreCase(request.getPublishType()) && publishedId != null && !publishedId.isBlank();

            PublishedSketch publishedSketch;
            PublishedSketchMeta meta;
            PublishedSketchMetrics metrics;

            if (isRepublish) {
                // Fetch the existing publication
                publishedSketch = publishedSketchRepository.findById(publishedId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Existing publication not found"));
                
                // Confirm user has access / ownership mapping
                List<UserToPublishedSketchesMapping> mappings = userToPublishedSketchesMappingRepository.findByPublishedSketchId(publishedId);
                boolean hasAccess = mappings.stream().anyMatch(m -> m.getUser().getId().equals(user.getId()));
                if (!hasAccess) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Access denied to existing publication");
                }

                // Update basic details
                publishedSketch.setName(sketch.getName());
                if (sketch.getType() != null && sketch.getType() == 3) {
                    publishedSketch.setCategory(detectPosterCategory(sketch, request.getCategory()));
                } else {
                    publishedSketch.setCategory(request.getCategory());
                }
                publishedSketch.setUpdatedAt(LocalDateTime.now());
                publishedSketch = publishedSketchRepository.save(publishedSketch);

                final PublishedSketch finalPublishedSketch = publishedSketch;

                // Fetch or create meta
                meta = publishedSketchMetaRepository.findByPublishedSketchId(publishedId)
                        .orElseGet(() -> {
                            PublishedSketchMeta m = new PublishedSketchMeta();
                            m.setPublishedSketch(finalPublishedSketch);
                            return m;
                        });
                meta.setDescription(request.getDescription());
                meta.setAcknowledgements(request.getAcknowledgements());
                meta.setReferencesText(request.getReferences());
                meta = publishedSketchMetaRepository.save(meta);
            } else {
                // Generate new IDs for new publication
                publishedId = UUID.randomUUID().toString();

                publishedSketch = new PublishedSketch();
                publishedSketch.setId(publishedId);
                publishedSketch.setSketch(sketch);
                publishedSketch.setName(sketch.getName());
                publishedSketch.setType(sketch.getType());
                if (sketch.getType() != null && sketch.getType() == 3) {
                    publishedSketch.setCategory(detectPosterCategory(sketch, request.getCategory()));
                } else {
                    publishedSketch.setCategory(request.getCategory());
                }
                // File relations attached below once the S3 duplicates are created
                publishedSketch = publishedSketchRepository.save(publishedSketch);

                // Create meta
                meta = new PublishedSketchMeta();
                meta.setPublishedSketch(publishedSketch);
                meta.setDescription(request.getDescription());
                meta.setAcknowledgements(request.getAcknowledgements());
                meta.setReferencesText(request.getReferences());
                meta = publishedSketchMetaRepository.save(meta);

                // Create default metrics
                metrics = new PublishedSketchMetrics();
                metrics.setPublishedSketch(publishedSketch);
                publishedSketchMetricsRepository.save(metrics);

                // Create ownership mapping entry
                UserToPublishedSketchesMapping mapping = new UserToPublishedSketchesMapping();
                mapping.setUser(user);
                mapping.setSketch(sketch);
                mapping.setPublishedSketch(publishedSketch);
                userToPublishedSketchesMappingRepository.save(mapping);
            }

            // --- S3 Duplicate Asset Creation (Fills in frozen paths) ---
            String pubScenegraphKey = "published/sketches/" + user.getId() + "/" + publishedId + "/scenegraph.json";
            String pubThumbnailKey = "published/sketches/" + user.getId() + "/" + publishedId + "/thumbnail.png";
            String pubDemoKey = "published/sketches/" + user.getId() + "/" + publishedId + "/demo.png";

            // 1. Process Scenegraph File
            FileAsset sourceDocument = sketchContent.forPublish(sketch).orElseThrow(() -> new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "This sketch has no saved content to publish yet."));
            FileAsset scenegraphFile;
            if (sketch.getType() == 1) { // 1 = Illustration, extract single slide by ID or index
                String targetSlideId = request.getSlideId();
                int activeSlideIdx = request.getActiveSlideIndex() != null ? request.getActiveSlideIndex() : 0;
                FileAsset extractedFile;

                try (InputStream is = fileService.download(sourceDocument.getId())) {
                    JsonNode root = objectMapper.readTree(is);
                    JsonNode layersNode = root.get("layers");

                    if (layersNode != null && layersNode.isArray() && layersNode.size() > 0) {
                        JsonNode activeSlide = null;

                        // Find by slide ID if provided
                        if (targetSlideId != null && !targetSlideId.isBlank()) {
                            for (JsonNode slideNode : layersNode) {
                                if (slideNode.has("id") && targetSlideId.equals(slideNode.get("id").asText())) {
                                    activeSlide = slideNode;
                                    break;
                                }
                            }
                        }

                        // Fallback to index if not found by ID
                        if (activeSlide == null) {
                            int indexToUse = Math.min(Math.max(0, activeSlideIdx), layersNode.size() - 1);
                            activeSlide = layersNode.get(indexToUse);
                        }

                        // Wrap inside a new scenegraph structure with a single slide/layer
                        ObjectNode newRoot = objectMapper.createObjectNode();
                        ArrayNode newLayers = objectMapper.createArrayNode();
                        newLayers.add(activeSlide);
                        newRoot.set("layers", newLayers);

                        // Carry over top-level canvas settings if present
                        if (root.has("colour")) newRoot.set("colour", root.get("colour"));
                        if (root.has("width")) newRoot.set("width", root.get("width"));
                        if (root.has("height")) newRoot.set("height", root.get("height"));
                        if (root.has("name")) newRoot.set("name", root.get("name"));
                        if (root.has("version")) newRoot.set("version", root.get("version"));

                        byte[] newBytes = objectMapper.writeValueAsString(newRoot).getBytes(StandardCharsets.UTF_8);
                        extractedFile = fileService.upload(bucket, pubScenegraphKey, newBytes, "application/json", user,
                                FileCategory.PUBLISHED_TEMPLATE);
                    } else {
                        // Fallback: Copy full file if slide structure is not array
                        extractedFile = fileService.copy(sourceDocument, pubScenegraphKey, user, FileCategory.PUBLISHED_TEMPLATE);
                    }
                } catch (Exception e) {
                    LOGGER.warning("Could not extract active slide, copying full scenegraph: " + e.getMessage());
                    extractedFile = fileService.copy(sourceDocument, pubScenegraphKey, user, FileCategory.PUBLISHED_TEMPLATE);
                }
                scenegraphFile = extractedFile;
            } else {
                // 3 = Poster (or any other type), copy full scenegraph file
                scenegraphFile = fileService.copy(sourceDocument, pubScenegraphKey, user, FileCategory.PUBLISHED_TEMPLATE);
            }

            // 2. Process Thumbnail and Demo Images
            FileAsset thumbnailFile = null;
            FileAsset demoFile = null;
            if (sketch.getThumbnailFile() != null) {
                // Published thumbnails must be viewable by any browsing user, not just the publisher.
                thumbnailFile = fileService.copy(sketch.getThumbnailFile(), pubThumbnailKey, user, FileCategory.PUBLISHED_TEMPLATE, true);
                demoFile = fileService.copy(sketch.getThumbnailFile(), pubDemoKey, user, FileCategory.PUBLISHED_TEMPLATE, true);
            }

            // Save actual file relations on model
            publishedSketch.setSketchFile(scenegraphFile);
            publishedSketch.setThumbnailFile(thumbnailFile);
            publishedSketch.setDemoFile(demoFile);
            publishedSketch = publishedSketchRepository.save(publishedSketch);

            // 3. Trigger asynchronous rendering to replace/generate the slide specific thumbnail and demo
            try {
                FileAsset targetScenegraphFile = (sketch.getType() == 1) ? scenegraphFile : sourceDocument;
                try (InputStream is = fileService.download(targetScenegraphFile.getId())) {
                    JsonNode root = objectMapper.readTree(is);
                    Map<String, Object> sceneGraphMap = objectMapper.convertValue(root, Map.class);
                    thumbnailRenderService.renderThumbnailAsync(user.getId(), publishedId, sceneGraphMap, pubThumbnailKey);
                }
            } catch (Exception e) {
                LOGGER.warning("Could not trigger thumbnail render for published sketch: " + e.getMessage());
            }

            Map<String, Object> body = new HashMap<>();
            body.put("publishedSketchId", publishedSketch.getId());
            body.put("name", publishedSketch.getName());
            body.put("sketchPath", scenegraphFile.getId());
            body.put("thumbnailPath", thumbnailFile != null ? thumbnailFile.getId() : null);

            return ResponseEntity.status(isRepublish ? HttpStatus.OK : HttpStatus.CREATED).body(body);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to publish sketch: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Retrieves full details for a single published template.
     */
    @GuestAccessible
    @TokenScope("library:read")
    @GetMapping("/published/{id}")
    public ResponseEntity<?> getPublishedTemplate(@PathVariable String id) {
        try {
            PublishedSketch ps = publishedSketchRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Template not found"));

            // Increment view count when detail modal opens
            PublishedSketchMetrics metrics = ps.getMetrics();
            if (metrics != null) {
                metrics.setViewCount(metrics.getViewCount() + 1);
                publishedSketchMetricsRepository.save(metrics);
            }

            Map<String, Object> map = new HashMap<>();
            map.put("id", ps.getId());
            map.put("title", ps.getName());
            map.put("category", ps.getCategory() != null ? ps.getCategory() : "");
            map.put("type", ps.getType());
            if (ps.getType() != null && ps.getType() == 3) {
                map.put("layout", ps.getCategory() != null ? ps.getCategory() : "Landscape");
                map.put("category", "Scientific Poster");
            }
            
            int views = metrics != null ? metrics.getViewCount() : 0;
            int downloads = metrics != null ? metrics.getUsageCount() : 0;
            int likes = metrics != null ? metrics.getLikeCount() : 0;

            map.put("views", formatStat(views));
            map.put("downloads", formatStat(downloads));
            map.put("likes", likes);

            PublishedSketchMeta meta = ps.getMeta();
            if (meta != null) {
                map.put("description", meta.getDescription());
                map.put("acknowledgements", meta.getAcknowledgements());
                map.put("references", meta.getReferencesText());
            } else {
                map.put("description", "");
                map.put("acknowledgements", "");
                map.put("references", "");
            }

            if (ps.getThumbnailFile() != null) {
                map.put("thumbnail", "/api/s3/download/" + ps.getThumbnailFile().getId());
            } else {
                map.put("thumbnail", null);
            }

            if (ps.getDemoFile() != null) {
                map.put("demoUrl", "/api/s3/download/" + ps.getDemoFile().getId());
            } else {
                map.put("demoUrl", map.get("thumbnail"));
            }

            // Resolve publisher/author details
            List<UserToPublishedSketchesMapping> mappings = userToPublishedSketchesMappingRepository.findByPublishedSketchId(ps.getId());
            if (!mappings.isEmpty()) {
                Users creator = mappings.get(0).getUser();
                map.put("author", Map.of(
                        "name", creator.getDisplayName() != null ? creator.getDisplayName() : "Anonymous",
                        "avatar", creator.getProfileImageUrl() != null ? creator.getProfileImageUrl() : "/vite.svg",
                        // No verification process exists yet; see CreatorController.
                        "verified", false
                ));
            } else {
                map.put("author", Map.of(
                        "name", "Anonymous",
                        "avatar", "/vite.svg",
                        "verified", false
                ));
            }

            return ResponseEntity.ok(map);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to get published template " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Public, unauthenticated provenance record for a published creation -- the target of a
     * "verification link" a researcher can cite in a paper without needing a SciSketch account.
     * Deliberately does NOT increment view count (unlike {@link #getPublishedTemplate}) -- a
     * citation check isn't a gallery "view" -- and returns a focused set of provenance fields
     * rather than the browsing-gallery response shape (no view/download/like counts).
     */
    @PublicEndpoint
    @GetMapping("/verify/{id}")
    public ResponseEntity<?> getVerification(@PathVariable String id) {
        try {
            PublishedSketch ps = publishedSketchRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Publication not found"));

            Map<String, Object> map = new HashMap<>();
            map.put("publishedSketchId", ps.getId());
            map.put("title", ps.getName());
            map.put("type", ps.getType());
            map.put("category", ps.getCategory() != null ? ps.getCategory() : "");
            map.put("publishedAt", ps.getCreatedAt() != null ? ps.getCreatedAt().toString() : null);
            map.put("lastUpdatedAt", ps.getUpdatedAt() != null ? ps.getUpdatedAt().toString() : null);

            PublishedSketchMeta meta = ps.getMeta();
            map.put("description", meta != null ? meta.getDescription() : "");
            map.put("acknowledgements", meta != null ? meta.getAcknowledgements() : "");
            map.put("references", meta != null ? meta.getReferencesText() : "");

            List<UserToPublishedSketchesMapping> mappings = userToPublishedSketchesMappingRepository.findByPublishedSketchId(ps.getId());
            if (!mappings.isEmpty()) {
                Users creator = mappings.get(0).getUser();
                map.put("creator", Map.of(
                        "name", creator.getDisplayName() != null ? creator.getDisplayName() : "Anonymous",
                        "institution", creator.getInstitution() != null ? creator.getInstitution() : ""
                ));
            } else {
                map.put("creator", Map.of("name", "Anonymous", "institution", ""));
            }

            if (ps.getThumbnailFile() != null) {
                map.put("thumbnailUrl", "/api/s3/download/" + ps.getThumbnailFile().getId());
            } else {
                map.put("thumbnailUrl", null);
            }

            return ResponseEntity.ok(map);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to get verification record for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Copies a published template scenegraph and thumbnail into a local copy for the active user.
     */
    @GuestAccessible
    @PostMapping("/published/{id}/use")
    public ResponseEntity<?> useTemplate(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            if (userId == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("error", "Sign up to use this template."));
            }
            Users user = resolveUser(userId);
            PublishedSketch ps = publishedSketchRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Template not found"));

            // 1. Create duplicate local copy of sketch
            Sketch newSketch = new Sketch();
            newSketch.setOwner(user);
            newSketch.setOrg(currentOrgResolver.resolveOrgEntity(userId));
            newSketch.setName(ps.getName());
            newSketch.setType(ps.getType());
            newSketch = sketchRepository.save(newSketch);

            // 2. Setup new S3 Keys
            String newS3Key = "sketches/" + userId + "/" + newSketch.getId() + "/scenegraph.json";
            String newThumbKey = "sketches/" + userId + "/" + newSketch.getId() + "/thumbnail.png";

            // 3. Duplicate scenegraph in S3
            if (ps.getSketchFile() != null) {
                newSketch.setFile(fileService.copy(ps.getSketchFile(), newS3Key, user, FileCategory.SKETCH));
            }

            // 4. Duplicate thumbnail in S3
            if (ps.getThumbnailFile() != null) {
                newSketch.setThumbnailFile(fileService.copy(ps.getThumbnailFile(), newThumbKey, user, FileCategory.SKETCH));
            }

            newSketch = sketchRepository.save(newSketch);

            // 5. Increment usage count in metrics
            PublishedSketchMetrics metrics = ps.getMetrics();
            if (metrics != null) {
                metrics.setUsageCount(metrics.getUsageCount() + 1);
                publishedSketchMetricsRepository.save(metrics);
            }

            // Return new sketch info
            Map<String, Object> body = new HashMap<>();
            body.put("id", newSketch.getId());
            body.put("type", newSketch.getType());
            body.put("name", newSketch.getName());

            return ResponseEntity.ok(body);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to use published template: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Likes a published template.
     */
    @GuestAccessible
    @PostMapping("/published/{id}/like")
    public ResponseEntity<?> likeTemplate(@AuthenticationPrincipal String userId, @PathVariable String id) {
        try {
            if (userId == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("error", "Sign up to like this template."));
            }
            PublishedSketch ps = publishedSketchRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Template not found"));

            PublishedSketchMetrics metrics = ps.getMetrics();
            if (metrics != null) {
                metrics.setLikeCount(metrics.getLikeCount() + 1);
                publishedSketchMetricsRepository.save(metrics);
                return ResponseEntity.ok(Map.of("likes", metrics.getLikeCount()));
            }
            return ResponseEntity.ok(Map.of("likes", 0));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to like template " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private boolean finalHasSlide(Sketch sketch, String slideId) {
        FileAsset document = sketchContent.forPublish(sketch).orElse(null);
        if (document == null) return false;
        try (InputStream is = fileService.download(document.getId())) {
            for (JsonNode layer : objectMapper.readTree(is).path("layers")) {
                if (slideId.equals(layer.path("id").asText())) return true;
            }
            return false;
        } catch (Exception e) {
            LOGGER.warning("Could not read the final revision of sketch " + sketch.getId() + ": " + e.getMessage());
            return false;
        }
    }

    private Sketch resolveSketch(String id, Users owner) {
        return sketchRepository.findById(id)
                .filter(s -> s.getOwner().getId().equals(owner.getId()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sketch not found or access denied"));
    }

    private String detectPosterCategory(Sketch sketch, String fallbackCategory) {
        FileAsset document = sketchContent.forPublish(sketch).orElse(null);
        if (document == null) {
            return fallbackCategory != null ? fallbackCategory : "Landscape";
        }
        try (InputStream is = fileService.download(document.getId())) {
            JsonNode root = objectMapper.readTree(is);
            JsonNode widthNode = root.get("width");
            JsonNode heightNode = root.get("height");
            if (widthNode != null && heightNode != null) {
                double width = widthNode.asDouble();
                double height = heightNode.asDouble();
                double ratio = width / height;
                if (ratio >= 0.95 && ratio <= 1.05) {
                    return "Square";
                } else if (ratio > 1.05) {
                    return "Landscape";
                } else {
                    return "Portrait";
                }
            }
        } catch (Exception e) {
            LOGGER.warning("Could not auto-detect poster category, using fallback: " + e.getMessage());
        }
        return fallbackCategory != null ? fallbackCategory : "Landscape";
    }

    /**
     * DTO Request structure
     */
    public static class PublishRequest {
        private String sketchId;
        private String description;
        private String references;
        private String acknowledgements;
        private Integer activeSlideIndex;
        private String slideId;
        private String publishType;
        private String existingPublishedSketchId;
        private String category;

        public String getSketchId() { return sketchId; }
        public void setSketchId(String sketchId) { this.sketchId = sketchId; }

        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }

        public String getReferences() { return references; }
        public void setReferences(String references) { this.references = references; }

        public String getAcknowledgements() { return acknowledgements; }
        public void setAcknowledgements(String acknowledgements) { this.acknowledgements = acknowledgements; }

        public Integer getActiveSlideIndex() { return activeSlideIndex; }
        public void setActiveSlideIndex(Integer activeSlideIndex) { this.activeSlideIndex = activeSlideIndex; }

        public String getSlideId() { return slideId; }
        public void setSlideId(String slideId) { this.slideId = slideId; }

        public String getPublishType() { return publishType; }
        public void setPublishType(String publishType) { this.publishType = publishType; }

        public String getExistingPublishedSketchId() { return existingPublishedSketchId; }
        public void setExistingPublishedSketchId(String existingPublishedSketchId) { this.existingPublishedSketchId = existingPublishedSketchId; }

        public String getCategory() { return category; }
        public void setCategory(String category) { this.category = category; }
    }
}
