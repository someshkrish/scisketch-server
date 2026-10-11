package com.scisketch.render.service;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchRevision;
import com.scisketch.render.repository.SketchRevisionRepository;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * The one place that decides WHICH stored document of a sketch a piece of code reads. A sketch has a
 * working document (what the editor loads and autosaves, {@code Sketch.file}) and, optionally, a FINAL
 * revision the owner chose to show other people. Other code must not reach for either file directly,
 * because "which document does this caller get?" is a decision, not a field read:
 * <ul>
 *   <li>{@link #live} -- the working document. For the owner's own machinery (previews, reference
 *       bookkeeping) that always works on what the editor holds.</li>
 *   <li>{@link #forReader} -- what a given person sees when they open, export or import from the sketch:
 *       people who can only VIEW it get the final revision if there is one; the owner and editors work on
 *       the live document.</li>
 *   <li>{@link #forPublish} -- what publishing or updating a published copy takes: the final revision if
 *       there is one, otherwise the live document.</li>
 * </ul>
 * Writes (the editor's autosave) are not routed through here; they always target the working document.
 */
@Service
public class SketchContent {

    private final SketchRevisionRepository revisions;
    private final AccessControlService access;

    public SketchContent(SketchRevisionRepository revisions, AccessControlService access) {
        this.revisions = revisions;
        this.access = access;
    }

    /** The working document, if the sketch has been saved at least once. */
    public Optional<FileAsset> live(Sketch sketch) {
        return Optional.ofNullable(sketch.getFile());
    }

    /** The sketch's final revision, if its owner has chosen one. */
    public Optional<SketchRevision> finalRevision(Sketch sketch) {
        return revisions.findFinal(sketch.getId());
    }

    /** The document {@code userId} sees when opening, exporting or importing from {@code sketch}. */
    public Optional<FileAsset> forReader(Sketch sketch, String userId) {
        Optional<SketchRevision> chosen = finalRevision(sketch);
        if (chosen.isEmpty() || !isViewerOnly(sketch, userId)) return live(sketch);   // no final: nothing to decide, no access lookup
        return Optional.of(chosen.get().getFile());
    }

    /** The document publishing (or updating a published copy of) {@code sketch} is taken from. */
    public Optional<FileAsset> forPublish(Sketch sketch) {
        return finalRevision(sketch).map(SketchRevision::getFile).or(() -> live(sketch));
    }

    /** True for someone who can see the sketch but not edit it (the owner always can). */
    private boolean isViewerOnly(Sketch sketch, String userId) {
        if (userId == null || sketch.getOwner().getId().equals(userId)) return false;
        return access.resolveSketchAccess(sketch.getId(), userId) == AccessLevel.VIEW;
    }
}
