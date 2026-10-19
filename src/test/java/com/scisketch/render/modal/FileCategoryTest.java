package com.scisketch.render.modal;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileCategoryTest {

    @Test
    void userContentCountsTowardUsageInTheStoragePageOrder() {
        assertEquals(List.of(FileCategory.SKETCH, FileCategory.DATASET, FileCategory.GRAPH,
                FileCategory.PROTEIN, FileCategory.UPLOAD, FileCategory.REVISION, FileCategory.NOTE_FILE), FileCategory.countedTowardUsage());
    }

    @Test
    void systemGeneratedAndTransientFilesNeverCount() {
        assertTrue(FileCategory.notCountedTowardUsage().containsAll(List.of(
                FileCategory.RENDITION, FileCategory.EXPORT, FileCategory.PUBLISHED_TEMPLATE,
                FileCategory.ICON, FileCategory.SYSTEM_USAGE)));
    }

    @Test
    void everyCategoryIsEitherCountedOrNot() {
        assertEquals(FileCategory.values().length,
                FileCategory.countedTowardUsage().size() + FileCategory.notCountedTowardUsage().size());
    }
}
