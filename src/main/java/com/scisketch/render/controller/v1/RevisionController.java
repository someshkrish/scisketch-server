package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.RevisionSource;
import com.scisketch.render.modal.SketchRevision;
import com.scisketch.render.service.RevisionCompareService;
import com.scisketch.render.service.RevisionException;
import com.scisketch.render.service.RevisionService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The editor's revision endpoints: save, list, restore, rename, delete. Deliberately not {@code @TokenScope}d,
 * so API tokens cannot reach them (MCP has its own revision tools). Every call needs EDIT on the sketch and only
 * ever sees the caller's own revisions. Failures come back as {@code {error, code}} like the rest of the API.
 */
@RestController
@RequestMapping("/sketch/v1/{sketchId}")
public class RevisionController {

    private final RevisionService revisions;
    private final RevisionCompareService compare;

    public RevisionController(RevisionService revisions, RevisionCompareService compare) {
        this.revisions = revisions;
        this.compare = compare;
    }

    @GetMapping("/revisions")
    public Map<String, Object> list(@AuthenticationPrincipal String userId, @PathVariable String sketchId) {
        RevisionService.Listing listing = revisions.list(userId, sketchId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("revisions", listing.revisions().stream().map(RevisionController::toDto).toList());
        out.put("baseRevisionId", listing.baseRevisionId());
        out.put("currentRevisionId", listing.currentRevisionId());
        out.put("totalMb", listing.totalMb());
        out.put("cap", listing.cap());
        out.put("canSetFinal", listing.canSetFinal());
        out.put("liveMatchesFinal", listing.liveMatchesFinal());
        return out;
    }

    @PostMapping("/revisions")
    public ResponseEntity<Map<String, Object>> create(@AuthenticationPrincipal String userId, @PathVariable String sketchId,
            @RequestBody Map<String, String> body) {
        SketchRevision created = revisions.create(userId, sketchId, body.get("name"), RevisionSource.UI, null);
        return ResponseEntity.status(HttpStatus.CREATED).body(toDto(created));
    }

    /** The revision's document, for the editor to load; also makes it the base of the next revision. */
    @PostMapping(value = "/revisions/{revisionId}/restore", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> restore(@AuthenticationPrincipal String userId, @PathVariable String sketchId,
            @PathVariable String revisionId) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .body(revisions.restoreForEditor(userId, sketchId, revisionId));
    }

    /** One slide of the revision drawn as a PNG (the History panel's preview). Revisions never change, so it can be cached. */
    @GetMapping(value = "/revisions/{revisionId}/render", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> render(@AuthenticationPrincipal String userId, @PathVariable String sketchId,
            @PathVariable String revisionId, @RequestParam(defaultValue = "0") int slideIndex, @RequestParam(defaultValue = "72") int dpi) {
        RevisionCompareService.RenderedSlide slide = compare.render(userId, sketchId, revisionId, null, Math.max(0, slideIndex),
                Math.max(48, Math.min(144, dpi)));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .body(slide.png());
    }

    @PatchMapping("/revisions/{revisionId}")
    public Map<String, Object> rename(@AuthenticationPrincipal String userId, @PathVariable String sketchId,
            @PathVariable String revisionId, @RequestBody Map<String, String> body) {
        return toDto(revisions.rename(userId, sketchId, revisionId, body.get("name")));
    }

    @DeleteMapping("/revisions/{revisionId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal String userId, @PathVariable String sketchId,
            @PathVariable String revisionId) {
        revisions.delete(userId, sketchId, revisionId);
        return ResponseEntity.noContent().build();
    }

    /** Several at once; ones that can't go (the final revision, unknown ids) are reported, not fatal. */
    @PostMapping("/revisions/delete")
    public Map<String, Object> deleteMany(@AuthenticationPrincipal String userId, @PathVariable String sketchId,
            @RequestBody Map<String, List<String>> body) {
        List<String> ids = body.get("ids");
        if (ids == null || ids.isEmpty() || ids.size() > RevisionService.MAX_PER_SKETCH) {
            throw new RevisionException(HttpStatus.BAD_REQUEST, "IDS_REQUIRED", "Choose the revisions to delete.");
        }
        RevisionService.BulkDelete result = revisions.deleteMany(userId, sketchId, ids);
        return Map.of("deleted", result.deleted(),
                "skipped", result.skipped().stream().map(s -> Map.of("id", s.id(), "code", s.code())).toList());
    }

    /**
     * Chooses the sketch's final revision, or with {@code {"revisionId": null}} clears it. Owner only: it decides
     * what people the sketch is shared with see, and what publishing takes. Not available to API tokens.
     */
    @PutMapping("/final")
    public Map<String, Object> setFinal(@AuthenticationPrincipal String userId, @PathVariable String sketchId,
            @RequestBody Map<String, String> body) {
        SketchRevision fin = revisions.setFinal(userId, sketchId, body.get("revisionId"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("finalRevisionId", fin == null ? null : fin.getId());
        return out;
    }

    @ExceptionHandler(RevisionException.class)
    public ResponseEntity<Map<String, String>> failed(RevisionException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("error", e.userMessage(), "code", e.code()));
    }

    static Map<String, Object> toDto(SketchRevision r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.getId());
        out.put("name", r.getName());
        out.put("parentId", r.getParentId());
        out.put("createdAt", r.getCreatedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toString());
        out.put("source", r.getSource().name());
        out.put("sourceLabel", r.getSourceLabel());
        out.put("slideCount", r.getSlideCount());
        out.put("sizeMb", r.getFile().getSizeMb());
        out.put("isFinal", r.isFinal());
        out.put("contentHash", r.getContentHash());
        return out;
    }
}
