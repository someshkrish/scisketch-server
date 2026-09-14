package com.scisketch.render.access;

/** NONE &lt; VIEW &lt; EDIT — the total order the permission ceiling and the
 * "highest grant wins" folder-inheritance rule both compare against. */
public enum AccessLevel {
    NONE,
    VIEW,
    EDIT;

    public boolean atLeast(AccessLevel other) {
        return this.ordinal() >= other.ordinal();
    }

    public static AccessLevel max(AccessLevel a, AccessLevel b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }
}
