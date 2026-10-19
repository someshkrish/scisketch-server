package com.scisketch.render.modal;

import java.util.Arrays;
import java.util.List;

/**
 * Which entity relation a FileAsset backs — drives the /storage/v1/usage
 * breakdown. Assigned by the entity the file ends up attached to, not by
 * the workflow that produced it (e.g. a chart-preview PNG that ends up as
 * Sketch.thumbnailFile is SKETCH, not GRAPH).
 */
public enum FileCategory {
    SKETCH(true),
    DATASET(true),
    GRAPH(true),
    PROTEIN(true),
    PUBLISHED_TEMPLATE(false),
    UPLOAD(true),
    // A user-saved snapshot of a sketch (sketch_revisions). The user's own content, so it counts toward
    // storage and has its own row on the Storage page. Only ever served by the revision endpoints.
    REVISION(true),
    // A file attached to a note (today: the PDF of a PDF note). The user's own content, so it counts toward storage;
    // only its owner can read it, and it is deleted together with its note.
    NOTE_FILE(true),
    EXPORT(false),
    // Platform/account overhead, not user creative content -- icons, avatars and anything
    // similar in future. Never counts toward an org's storage usage.
    ICON(false),
    SYSTEM_USAGE(false),
    // Derived, system-generated images (low-resolution slide/graph previews for the
    // pickers). System storage: never counts toward a user's or workspace's usage. Readable by
    // anyone who can VIEW the source sketch (FileAccessService), not only the file's owner.
    RENDITION(false);

    private final boolean countsTowardUsage;

    FileCategory(boolean countsTowardUsage) {
        this.countsTowardUsage = countsTowardUsage;
    }

    /**
     * Whether files of this category are the user's own content and so count toward the workspace's
     * storage quota and appear in the Storage page's breakdown. The single source for every usage
     * query (Storage page, License page, quota check) -- add a category here, not in a list.
     */
    public boolean countsTowardUsage() {
        return countsTowardUsage;
    }

    /** The categories that count toward usage, in declaration order (the Storage page's row order). */
    public static List<FileCategory> countedTowardUsage() {
        return Arrays.stream(values()).filter(FileCategory::countsTowardUsage).toList();
    }

    /** The categories that never count; what the usage queries pass as "excluded". */
    public static List<FileCategory> notCountedTowardUsage() {
        return Arrays.stream(values()).filter(c -> !c.countsTowardUsage).toList();
    }
}
