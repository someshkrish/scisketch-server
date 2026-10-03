package com.scisketch.render.modal;

/**
 * Lifecycle of a {@link SketchRenderAsset}'s preview image. PENDING = needs (re)rendering
 * (new, or its content hash changed); READY = {@code lowFile} matches {@code contentHash};
 * FAILED = the last render attempt failed (see {@code error}).
 */
public enum RenderAssetStatus {
    PENDING,
    READY,
    FAILED
}
