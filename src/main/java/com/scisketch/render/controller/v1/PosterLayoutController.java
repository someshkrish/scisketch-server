package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.poster.*;
import com.scisketch.render.service.PosterLayoutService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.logging.Logger;

/**
 * PosterLayoutController
 *
 * Exposes the poster grid computation algorithms (applySectionInsertion, canDrop,
 * healLayoutState) as authenticated REST endpoints.
 *
 * All endpoints are stateless — they receive a layoutState snapshot, compute
 * the new state, and return it. The caller is responsible for persisting the result.
 *
 * Base path: /sketch/v1/poster (proxied from frontend as /api/sketch/v1/poster)
 */
@RestController
@RequestMapping("/sketch/v1/poster")
public class PosterLayoutController {

    private static final Logger LOGGER = Logger.getLogger(PosterLayoutController.class.getName());

    private final PosterLayoutService posterLayoutService;

    public PosterLayoutController(PosterLayoutService posterLayoutService) {
        this.posterLayoutService = posterLayoutService;
    }

    /**
     * POST /sketch/v1/poster/insert-section
     *
     * Handles both root-level section insertion (INSERT_SECTION / ADD_SECTION)
     * and nested content insertion (INSERT_CONTENT) from the poster reducer.
     *
     * When parentSubType is present, runs canDrop() validation first.
     * Returns 400 with { allowed: false, reason: "..." } if rejected.
     */
    @PostMapping("/insert-section")
    public ResponseEntity<InsertSectionResponse> insertSection(
            @AuthenticationPrincipal String userId,
            @RequestBody InsertSectionRequest req) {
        try {
            // canDrop check for content insertions (parentSubType is only set for insertContent)
            if (req.getParentSubType() != null && req.getSubType() != null) {
                boolean allowed = posterLayoutService.canDrop(
                        req.getParentSubType(),
                        req.getSubType(),
                        req.getExistingChildSubTypes()
                );
                if (!allowed) {
                    return ResponseEntity.badRequest().body(new InsertSectionResponse(
                            req.getLayoutState(),
                            req.getNumCols(),
                            req.getNumRows(),
                            false,
                            "Rule violation: cannot add '" + req.getSubType() + "' to '" + req.getParentSubType() + "'"
                    ));
                }
            }

            InsertSectionResponse result = posterLayoutService.applySectionInsertion(
                    req.getLayoutState(),
                    req.getNumCols(),
                    req.getNumRows(),
                    req.getInsertion(),
                    req.getNewSectionId(),
                    req.getSubType()
            );
            return ResponseEntity.ok(result);

        } catch (Exception e) {
            LOGGER.severe("insert-section failed: " + e.getMessage());
            return ResponseEntity.internalServerError().body(new InsertSectionResponse(
                    req.getLayoutState(), req.getNumCols(), req.getNumRows(), false, e.getMessage()
            ));
        }
    }

    /**
     * POST /sketch/v1/poster/heal-layout
     *
     * After deleting a section or content node, expands adjacent neighbors to fill
     * the gap. Used by the DELETE_NODE reducer case.
     *
     * Returns the healed layoutState.
     */
    @PostMapping("/heal-layout")
    public ResponseEntity<HealLayoutResponse> healLayout(
            @AuthenticationPrincipal String userId,
            @RequestBody HealLayoutRequest req) {
        try {
            Map<String, LayoutNode> healed = posterLayoutService.healLayoutState(
                    req.getLayoutState(),
                    req.getDeletedNode()
            );
            return ResponseEntity.ok(new HealLayoutResponse(healed));
        } catch (Exception e) {
            LOGGER.severe("heal-layout failed: " + e.getMessage());
            return ResponseEntity.internalServerError().build();
        }
    }
}
