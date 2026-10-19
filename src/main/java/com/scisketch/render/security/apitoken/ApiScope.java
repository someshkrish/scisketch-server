package com.scisketch.render.security.apitoken;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Catalogue of scopes an API token can carry. The string value is what is stored in
 * {@code api_tokens.scopes} and named in {@link TokenScope}. Delete scopes are separate and
 * flagged {@code destructive} so the UI can warn and never include them in a preset.
 */
public enum ApiScope {
    PROFILE_READ("profile:read", "profile", false),
    LIBRARY_READ("library:read", "library", false),
    SKETCH_READ("sketch:read", "sketch", false),
    SKETCH_WRITE("sketch:write", "sketch", false),
    SKETCH_DELETE("sketch:delete", "sketch", true),
    DATASET_READ("dataset:read", "dataset", false),
    DATASET_WRITE("dataset:write", "dataset", false),
    DATASET_DELETE("dataset:delete", "dataset", true),
    GRAPH_READ("graph:read", "graph", false),
    GRAPH_WRITE("graph:write", "graph", false),
    GRAPH_DELETE("graph:delete", "graph", true),
    EXPORT_CREATE("export:create", "export", false),
    /** Append-only: create notes and list notebook names. Cannot read, edit or delete a note. The browser extension holds only this. */
    NOTES_CAPTURE("notes:capture", "notes", false),
    NOTES_READ("notes:read", "notes", false),
    NOTES_WRITE("notes:write", "notes", false),
    NOTES_DELETE("notes:delete", "notes", true);

    private final String value;
    private final String group;
    private final boolean destructive;

    ApiScope(String value, String group, boolean destructive) {
        this.value = value;
        this.group = group;
        this.destructive = destructive;
    }

    public String value() { return value; }
    public String group() { return group; }
    public boolean destructive() { return destructive; }

    public static Optional<ApiScope> fromValue(String value) {
        return Arrays.stream(values()).filter(s -> s.value.equals(value)).findFirst();
    }

    public static Set<String> allValues() {
        return Arrays.stream(values()).map(ApiScope::value).collect(Collectors.toSet());
    }

    /**
     * True if a token holding {@code granted} may call something that requires {@code required}.
     * Exact match, or a {@code :write} grant satisfying the same resource's {@code :read}
     * (you cannot edit what you cannot read). Delete never implies anything and is never implied.
     */
    public static boolean satisfies(Set<String> granted, String required) {
        if (TokenScope.ANY.equals(required)) {
            return !granted.isEmpty();
        }
        if (granted.contains(required)) {
            return true;
        }
        if (required.endsWith(":read")) {
            String resource = required.substring(0, required.length() - ":read".length());
            return granted.contains(resource + ":write");
        }
        // Whoever may write notes may also add one. The reverse never holds: capture cannot read, edit or delete.
        if (NOTES_CAPTURE.value.equals(required)) {
            return granted.contains(NOTES_WRITE.value);
        }
        return false;
    }
}
