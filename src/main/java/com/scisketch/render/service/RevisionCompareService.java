package com.scisketch.render.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.SketchRevision;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;

/**
 * Looks at saved revisions without changing anything: compares two of them (or one against the current
 * document) as a unified diff, and draws any slide of one. A "ref" is a revision id or the word
 * {@code current} for the sketch's working document. Everything here needs EDIT on the sketch and only sees the
 * caller's own revisions, like {@link RevisionService}.
 */
@Service
public class RevisionCompareService {
    public static final String CURRENT = "current";
    /** A diff longer than this is cut at a line, so a result always fits the model's context. */
    static final int MAX_DIFF_CHARS = 55_000;

    private final RevisionService revisions;
    private final SlideRenderPrep slidePrep;
    private final PlatformRenderClient platform;
    private final ObjectMapper mapper;

    public RevisionCompareService(RevisionService revisions, SlideRenderPrep slidePrep, PlatformRenderClient platform, ObjectMapper mapper) {
        this.revisions = revisions;
        this.slidePrep = slidePrep;
        this.platform = platform;
        this.mapper = mapper;
    }

    /** A document to look at: {@code label} is the revision's name, or "current". */
    public record Doc(String ref, String label, JsonNode json) {
    }

    public record Comparison(String uri, String filename, String aLabel, String bLabel, String diff, boolean identical,
            int added, int removed, boolean truncated) {
    }

    public record RenderedSlide(byte[] png, String label, String slideId, String slideTitle, int slideIndex, int slideCount) {
    }

    public Doc load(String userId, String sketchId, String ref) {
        if (CURRENT.equals(ref)) {
            return new Doc(CURRENT, CURRENT, parse(revisions.liveSnapshot(userId, sketchId)));
        }
        SketchRevision revision = revisions.get(userId, sketchId, ref);
        return new Doc(revision.getId(), revision.getName(), parse(revisions.snapshot(userId, sketchId, ref)));
    }

    /**
     * @param aRef    the "before" side; null means the revision {@code bRef} was based on (for {@code current}: the revision the working copy derives from)
     * @param slideId limit the comparison to one slide, or null for the whole document
     */
    public Comparison compare(String userId, String sketchId, String aRef, String bRef, String slideId) {
        String from = aRef != null ? aRef : defaultBefore(userId, sketchId, bRef);
        Doc a = load(userId, sketchId, from);
        Doc b = load(userId, sketchId, bRef);
        if (slideId != null && !SceneGraphText.hasSlide(a.json(), slideId) && !SceneGraphText.hasSlide(b.json(), slideId)) {
            throw new RevisionException(HttpStatus.NOT_FOUND, "SLIDE_NOT_FOUND", "That slide isn't in either of the two documents.");
        }

        String aName = "rev:" + shortRef(a.ref()) + " \"" + a.label() + "\"";
        String bName = "rev:" + shortRef(b.ref()) + " \"" + b.label() + "\"";
        String diff = SceneGraphDiff.unified(aName, bName, SceneGraphText.render(a.json(), slideId), SceneGraphText.render(b.json(), slideId));
        boolean truncated = false;
        if (diff.length() > MAX_DIFF_CHARS) {
            int cut = diff.lastIndexOf('\n', MAX_DIFF_CHARS);
            diff = diff.substring(0, cut < 0 ? MAX_DIFF_CHARS : cut + 1)
                    + "\\ diff truncated here to fit the result limit; pass slideId to compare one slide\n";
            truncated = true;
        }
        int[] changes = SceneGraphDiff.countChanges(diff);
        String name = shortRef(a.ref()) + ".." + shortRef(b.ref()) + (slideId == null ? "" : "-" + slideId) + ".diff";
        return new Comparison("scisketch://sketch/" + sketchId + "/diff/" + name, name, a.label(), b.label(), diff, diff.isEmpty(),
                changes[0], changes[1], truncated);
    }

    /** Draws one slide of a revision (or of the current document). Null slideId and slideIndex = the first slide. */
    public RenderedSlide render(String userId, String sketchId, String ref, String slideId, Integer slideIndex, double dpi) {
        Doc doc = load(userId, sketchId, ref);
        int count = doc.json().path("layers").size();
        if (count == 0) {
            throw new RevisionException(HttpStatus.CONFLICT, "NOTHING_TO_DRAW", "This document has no slides, so there is nothing to draw.");
        }
        SlideRenderPrep.Prepared slide = slidePrep.prepare(doc.json(), userId, slideId, slideIndex);
        if (slide == null) {
            throw new RevisionException(HttpStatus.NOT_FOUND, "SLIDE_NOT_FOUND", "Slide not found in that revision.");
        }
        byte[] png = platform.renderSlide(slide.document(), slide.slideId(), dpi);
        return new RenderedSlide(png, doc.label(), slide.slideId(), slide.title(), slide.index(), count);
    }

    private String defaultBefore(String userId, String sketchId, String bRef) {
        String parent = CURRENT.equals(bRef)
                ? revisions.list(userId, sketchId).baseRevisionId()
                : revisions.get(userId, sketchId, bRef).getParentId();
        if (parent == null) {
            throw new RevisionException(HttpStatus.BAD_REQUEST, "NO_PARENT",
                    "There is nothing earlier to compare with. Give revisionA (a revision id, or current).");
        }
        return parent;
    }

    private JsonNode parse(byte[] bytes) {
        try {
            return mapper.readTree(bytes);
        } catch (IOException e) {
            throw new RevisionException(HttpStatus.BAD_GATEWAY, "READ_FAILED", "A saved document could not be read.");
        }
    }

    private static String shortRef(String ref) {
        return CURRENT.equals(ref) ? CURRENT : ref.substring(0, Math.min(8, ref.length()));
    }
}
