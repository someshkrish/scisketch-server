package com.scisketch.render.service;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.repository.SketchRevisionRepository;

import static org.mockito.Mockito.mock;

/** A {@link SketchContent} for tests that don't care about revisions: no sketch has a final revision, so the live document is always used. */
public final class SketchContentTestSupport {
    private SketchContentTestSupport() {
    }

    public static SketchContent plain() {
        return new SketchContent(mock(SketchRevisionRepository.class), mock(AccessControlService.class));
    }
}
