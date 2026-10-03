package com.scisketch.render.modal;

/**
 * Which entity relation a FileAsset backs — drives the /storage/v1/usage
 * breakdown. Assigned by the entity the file ends up attached to, not by
 * the workflow that produced it (e.g. a chart-preview PNG that ends up as
 * Sketch.thumbnailFile is SKETCH, not GRAPH).
 */
public enum FileCategory {
    SKETCH,
    DATASET,
    GRAPH,
    PROTEIN,
    PUBLISHED_TEMPLATE,
    UPLOAD,
    EXPORT,
    ICON,
    // Platform/account overhead, not user creative content -- avatars and anything
    // similar in future. Deliberately left out of StorageController's
    // DISPLAYED_CATEGORIES, same as ICON, so it never counts toward org storage usage.
    SYSTEM_USAGE,
    // Derived, system-generated images (low-resolution slide/graph previews for the
    // pickers). System storage: added to StorageController.EXCLUDED_CATEGORIES so it
    // never counts toward a user's or workspace's usage. Readable by anyone who can VIEW
    // the source sketch (FileAccessService), not only the file's owner.
    RENDITION
}
