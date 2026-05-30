package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.Illustration;
import com.scisketch.render.modal.IllustrationDTO;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.IllustrationRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.S3Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping({"/illustration/v1", "/sketch/v1"})
public class IllustrationController {

    private static final Logger LOGGER = Logger.getLogger(IllustrationController.class.getName());

    /**
     * Prefix used to build download URLs returned to the client.
     * The Vite/webpack proxy maps /api/s3/... → server /s3/...
     */
    private static final String S3_DOWNLOAD_BASE = "/api/s3/download/";

    private final IllustrationRepository illustrationRepository;
    private final UsersRepository usersRepository;
    private final S3Service s3Service;
    private final String bucket;

    public IllustrationController(IllustrationRepository illustrationRepository,
                                  UsersRepository usersRepository,
                                  S3Service s3Service,
                                  @Value("${s3.bucket:protein-assets}") String bucket) {
        this.illustrationRepository = illustrationRepository;
        this.usersRepository = usersRepository;
        this.s3Service = s3Service;
        this.bucket = bucket;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // GET /illustration/v1/list
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns all illustrations owned by the authenticated user,
     * ordered newest-updated first.
     */
    @GetMapping("/list")
    public ResponseEntity<?> listIllustrations(@AuthenticationPrincipal String userId) {
        try {
            Users user = resolveUser(userId);
            List<Illustration> illustrations = illustrationRepository.findByOwnerOrderByUpdatedAtDesc(user);
            List<IllustrationDTO> dtos = illustrations.stream()
                    .map(ill -> IllustrationDTO.from(ill, S3_DOWNLOAD_BASE))
                    .toList();
            return ResponseEntity.ok(dtos);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to list illustrations: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // POST /illustration/v1/create
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Creates a new illustration DB record with an initial empty scene graph
     * uploaded to S3.
     *
     * Request body: { "name": "Untitled Illustration" }
     * Returns:      IllustrationDTO (with id, s3Key, sceneGraphUrl)
     */
    @PostMapping("/create")
    public ResponseEntity<?> createIllustration(
            @AuthenticationPrincipal String userId,
            @RequestBody Map<String, String> body) {
        try {
            Users user = resolveUser(userId);

            String name = body.getOrDefault("name", "Untitled Illustration").trim();
            if (name.isBlank()) name = "Untitled Illustration";

            Illustration ill = new Illustration();
            ill.setOwner(user);
            ill.setName(name);

            // Set type if provided, otherwise defaults to 1 (Illustration)
            try {
                Object typeObj = body.get("type");
                if (typeObj != null) {
                    ill.setType(Integer.valueOf(typeObj.toString()));
                }
            } catch (Exception e) {
                LOGGER.warning("Invalid type provided: " + body.get("type"));
            }

            // Persist first to get the auto-generated UUID
            ill = illustrationRepository.save(ill);

            // Build a structured S3 key: illustrations/{userId}/{illId}/scenegraph.json
            String s3Key = buildS3Key(userId, ill.getId());
            ill.setS3Key(s3Key);

            // Upload a minimal empty scene graph so the key always exists
            byte[] emptyGraph = "{}".getBytes(StandardCharsets.UTF_8);
            s3Service.uploadBytes(bucket, s3Key, emptyGraph, "application/json");

            ill = illustrationRepository.save(ill);
            return ResponseEntity.ok(IllustrationDTO.from(ill, S3_DOWNLOAD_BASE));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to create illustration: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PUT /illustration/v1/{id}/scenegraph
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Uploads (or replaces) the scene graph JSON for an existing illustration.
     * The request body is the raw JSON string of the scene graph.
     *
     * Also updates the illustration name if a "name" query param is supplied.
     */
    @PutMapping(value = "/{id}/scenegraph", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> syncSceneGraph(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestParam(required = false) String name,
            @RequestBody String sceneGraphJson) {
        try {
            Users user = resolveUser(userId);
            Illustration ill = resolveIllustration(id, user);

            // Ensure S3 key is set (might be missing on very old records)
            if (ill.getS3Key() == null || ill.getS3Key().isBlank()) {
                ill.setS3Key(buildS3Key(userId, id));
            }

            // Update name if provided
            if (name != null && !name.isBlank()) {
                ill.setName(name.trim());
            }

            byte[] data = sceneGraphJson.getBytes(StandardCharsets.UTF_8);
            s3Service.uploadBytes(bucket, ill.getS3Key(), data, "application/json");

            illustrationRepository.save(ill); // bumps updatedAt via @PreUpdate
            return ResponseEntity.ok(Map.of("synced", true, "s3Key", ill.getS3Key()));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to sync scene graph for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // GET /illustration/v1/{id}/scenegraph
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Streams the scene graph JSON from S3.
     */
    @GetMapping("/{id}/scenegraph")
    public ResponseEntity<?> getSceneGraph(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Illustration ill = resolveIllustration(id, user);

            if (ill.getS3Key() == null || ill.getS3Key().isBlank()) {
                // No scene graph stored yet — return an empty object
                return ResponseEntity.ok()
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{}");
            }

            InputStream stream = s3Service.downloadFile(bucket, ill.getS3Key());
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

    // ─────────────────────────────────────────────────────────────────────────
    // POST /illustration/v1/{id}/thumbnail
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Accepts a PNG image (multipart/form-data, field name "file") captured
     * from the first slide's Konva canvas, uploads it to S3, and stores the
     * thumbnail key on the illustration record.
     */
    @PostMapping(value = "/{id}/thumbnail", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadThumbnail(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestParam("file") MultipartFile file) {
        try {
            Users user = resolveUser(userId);
            Illustration ill = resolveIllustration(id, user);

            String thumbKey = "illustrations/" + userId + "/" + id + "/thumbnail.png";
            byte[] data = file.getBytes();
            s3Service.uploadBytes(bucket, thumbKey, data, "image/png");

            ill.setThumbnailKey(thumbKey);
            illustrationRepository.save(ill);

            return ResponseEntity.ok(Map.of(
                    "thumbnailKey", thumbKey,
                    "thumbnailUrl", S3_DOWNLOAD_BASE + thumbKey
            ));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to upload thumbnail for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // PUT /illustration/v1/{id}/rename
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Updates the name of an existing illustration.
     * Expects JSON: { "name": "New Project Name" }
     */
    @PutMapping(value = "/{id}/rename", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> renameIllustration(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, String> body) {
        try {
            Users user = resolveUser(userId);
            Illustration ill = resolveIllustration(id, user);

            String name = body.get("name");
            if (name == null || name.trim().isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Name cannot be empty"));
            }

            ill.setName(name.trim());
            illustrationRepository.save(ill);

            return ResponseEntity.ok(IllustrationDTO.from(ill, S3_DOWNLOAD_BASE));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to rename illustration " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // DELETE /illustration/v1/{id}
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Deletes an illustration from the database and removes its associated
     * scene graph and thumbnail from S3.
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteIllustration(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Illustration ill = resolveIllustration(id, user);

            // Delete associated S3 objects if they exist
            if (ill.getS3Key() != null && !ill.getS3Key().isBlank()) {
                s3Service.deleteFile(bucket, ill.getS3Key());
            }
            if (ill.getThumbnailKey() != null && !ill.getThumbnailKey().isBlank()) {
                s3Service.deleteFile(bucket, ill.getThumbnailKey());
            }

            // Delete from database
            illustrationRepository.delete(ill);

            return ResponseEntity.ok(Map.of("message", "Illustration deleted successfully", "id", id));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete illustration " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private Illustration resolveIllustration(String id, Users owner) {
        return illustrationRepository.findById(id)
                .filter(ill -> ill.getOwner().getId().equals(owner.getId()))
                .orElseThrow(() -> new ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND,
                        "Illustration not found or access denied"));
    }

    /** Structured S3 key: illustrations/{userId}/{illustrationId}/scenegraph.json */
    private static String buildS3Key(String userId, String illustrationId) {
        return "illustrations/" + userId + "/" + illustrationId + "/scenegraph.json";
    }
}
