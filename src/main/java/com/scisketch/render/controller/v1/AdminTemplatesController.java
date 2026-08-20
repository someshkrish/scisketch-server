package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.PublishedSketch;
import com.scisketch.render.modal.PublishedSketchMetrics;
import com.scisketch.render.modal.UserToPublishedSketchesMapping;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.PublishedSketchRepository;
import com.scisketch.render.repository.UserToPublishedSketchesMappingRepository;
import com.scisketch.render.service.FileService;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 5a -- minimal admin oversight of published templates
 * ({@link PublishedSketch}, the community/portfolio template gallery any
 * signed-in user can already publish to via the existing
 * {@code POST /sketch/v1/publish}). This controller adds nothing to how a
 * template gets published -- that flow is unchanged and open to any user,
 * exactly as before. It adds the two things Salt's original "hard scope"
 * asked for and nothing else: a list an admin can review, and the ability
 * to unpublish. Gated entirely by SecurityConfig's /admin/** ->
 * ROLE_ADMIN rule, so no per-method check is needed here.
 *
 * <p>Naming note: "publish/unpublish" here means {@link PublishedSketch}
 * templates -- published <b>icons</b> are a separate surface entirely,
 * managed by {@link AdminIconController}. Do not conflate the two.</p>
 */
@RestController
@RequestMapping("/admin/v1/templates")
public class AdminTemplatesController {

    private final PublishedSketchRepository publishedSketchRepository;
    private final UserToPublishedSketchesMappingRepository userToPublishedSketchesMappingRepository;
    private final FileService fileService;

    public AdminTemplatesController(
            PublishedSketchRepository publishedSketchRepository,
            UserToPublishedSketchesMappingRepository userToPublishedSketchesMappingRepository,
            FileService fileService) {
        this.publishedSketchRepository = publishedSketchRepository;
        this.userToPublishedSketchesMappingRepository = userToPublishedSketchesMappingRepository;
        this.fileService = fileService;
    }

    @GetMapping
    public ResponseEntity<?> list() {
        List<PublishedSketch> all = publishedSketchRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt"));
        List<Map<String, Object>> dtos = all.stream().map(this::toDto).toList();
        return ResponseEntity.ok(dtos);
    }

    /**
     * Unpublishes a template: removes the ownership mapping(s), the
     * {@link PublishedSketch} row itself (JPA cascades its meta/metrics
     * via the entity's own OneToOne mappings), and the three S3-backed
     * FileAssets (scenegraph/thumbnail/demo) it owns -- freeing the actual
     * storage, not just hiding the row. This never touches the original
     * sketch the template was published from.
     */
    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<?> unpublish(@PathVariable String id) {
        PublishedSketch ps = publishedSketchRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Template not found"));

        List<UserToPublishedSketchesMapping> mappings =
                userToPublishedSketchesMappingRepository.findByPublishedSketchId(id);
        userToPublishedSketchesMappingRepository.deleteAll(mappings);

        String sketchFileId = ps.getSketchFile() != null ? ps.getSketchFile().getId() : null;
        String thumbnailFileId = ps.getThumbnailFile() != null ? ps.getThumbnailFile().getId() : null;
        String demoFileId = ps.getDemoFile() != null ? ps.getDemoFile().getId() : null;

        publishedSketchRepository.delete(ps);

        fileService.delete(sketchFileId);
        fileService.delete(thumbnailFileId);
        fileService.delete(demoFileId);

        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> toDto(PublishedSketch ps) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("id", ps.getId());
        dto.put("name", ps.getName());
        dto.put("category", ps.getCategory());
        dto.put("type", ps.getType());
        dto.put("createdAt", ps.getCreatedAt() != null ? ps.getCreatedAt().toString() : null);

        dto.put("thumbnail", ps.getThumbnailFile() != null
                ? "/api/s3/download/" + ps.getThumbnailFile().getId()
                : null);

        PublishedSketchMetrics metrics = ps.getMetrics();
        dto.put("views", metrics != null ? metrics.getViewCount() : 0);
        dto.put("downloads", metrics != null ? metrics.getUsageCount() : 0);

        List<UserToPublishedSketchesMapping> mappings =
                userToPublishedSketchesMappingRepository.findByPublishedSketchId(ps.getId());
        if (!mappings.isEmpty()) {
            Users publisher = mappings.get(0).getUser();
            dto.put("publisherName", publisher.getDisplayName());
            dto.put("publisherEmail", publisher.getEmail());
        } else {
            dto.put("publisherName", null);
            dto.put("publisherEmail", null);
        }

        return dto;
    }
}
