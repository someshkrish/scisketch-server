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
    ICON
}
