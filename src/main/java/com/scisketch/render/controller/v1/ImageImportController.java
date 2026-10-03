package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.ImageImportService;
import com.scisketch.render.service.ImageImportService.ImportedImage;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Import a slide or graph into a sketch as a new PNG at a chosen resolution. See
 * {@link ImageImportService} for the flow, limits and why the result is an independent upload.
 *
 * <ul>
 *   <li>{@code POST /import/v1/slide}  {@code {targetSketchId, sketchId, slideId, dpi, frameWidthIn?, frameHeightIn?}}
 *       (with a frame, dpi is the resolution inside that frame; without, it is relative to the slide's native size)</li>
 *   <li>{@code POST /import/v1/graph}  {@code {targetSketchId, graphId, chartType, body, dpi}}</li>
 * </ul>
 * Errors: 400 bad input, 403/404 access, 413 storage full or image too large, 422 cannot be
 * rendered, 429 too many imports, 502 render service down.
 */
@RestController
@RequestMapping("/import/v1")
public class ImageImportController {

    private final ImageImportService imageImportService;
    private final UsersRepository usersRepository;

    public ImageImportController(ImageImportService imageImportService, UsersRepository usersRepository) {
        this.imageImportService = imageImportService;
        this.usersRepository = usersRepository;
    }

    public record SlideImportRequest(String targetSketchId, String sketchId, String slideId, Integer dpi,
                                     Double frameWidthIn, Double frameHeightIn) {
    }

    public record GraphImportRequest(String targetSketchId, String graphId, String chartType,
                                     Map<String, Object> body, Integer dpi) {
    }

    @PostMapping("/slide")
    public ImportedImage importSlide(@AuthenticationPrincipal String userId, @RequestBody SlideImportRequest req) {
        Users user = requireUser(userId);
        if (blank(req.targetSketchId()) || blank(req.sketchId()) || blank(req.slideId()) || req.dpi() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targetSketchId, sketchId, slideId and dpi are required");
        }
        return imageImportService.importSlide(user, req.targetSketchId(), req.sketchId(), req.slideId(), req.dpi(),
                req.frameWidthIn(), req.frameHeightIn());
    }

    @PostMapping("/graph")
    public ImportedImage importGraph(@AuthenticationPrincipal String userId, @RequestBody GraphImportRequest req) {
        Users user = requireUser(userId);
        if (blank(req.targetSketchId()) || blank(req.graphId()) || req.dpi() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targetSketchId, graphId and dpi are required");
        }
        return imageImportService.importGraph(user, req.targetSketchId(), req.graphId(), req.chartType(), req.body(), req.dpi());
    }

    private Users requireUser(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
