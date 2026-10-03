package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.controller.v1.SketchController;
import com.scisketch.render.mcp.McpProtocol;
import com.scisketch.render.mcp.McpToolException;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Reads and edits a sketch's scene graph on behalf of an MCP tool, safely:
 * <ul>
 *   <li>everything goes through {@link SketchController} (the same code the web editor uses), so access
 *       checks, storage quota, slide metadata, file references and thumbnail refresh all still happen;</li>
 *   <li>an edit must quote the {@code revision} (a content hash) the caller read; if the saved content
 *       differs -- the user edited meanwhile -- the edit is refused instead of overwriting their work;</li>
 *   <li>read-compare-write runs under a per-sketch lock so two tool calls cannot interleave.</li>
 * </ul>
 * Limit: the web editor's autosave does not take this lock or check revisions, so an edit made while the
 * sketch is open in the editor can still be overwritten by the next autosave (and vice versa). The tool
 * descriptions tell the model to say so.
 */
@Component
public class SketchEditor {
    static final int MAX_DOCUMENT_BYTES = 8 * 1024 * 1024;
    private static final int LOCK_STRIPES = 64;

    private final SketchController sketches;
    private final ObjectMapper mapper;
    private final Lock[] locks = new Lock[LOCK_STRIPES];

    public SketchEditor(SketchController sketches, ObjectMapper mapper) {
        this.sketches = sketches;
        this.mapper = mapper;
        for (int i = 0; i < LOCK_STRIPES; i++) locks[i] = new ReentrantLock();
    }

    /** A sketch's parsed scene-graph document plus what an edit needs to know about it. */
    public record Snapshot(ObjectNode doc, String revision, int type, boolean canEdit, String name) {
        public boolean poster() {
            return SceneOps.isPoster(type);
        }
    }

    /** The edit itself: mutates {@code doc} in place and returns the result to show the model. */
    @FunctionalInterface
    public interface Mutation {
        Object apply(ObjectNode doc, boolean poster);
    }

    public record EditResult(String revision, Object result) {
    }

    public Snapshot read(String userId, String sketchId) {
        JsonNode info = toJson(sketches.getSketch(userId, sketchId));
        byte[] raw = readBytes(sketches.getSceneGraph(userId, sketchId));
        ObjectNode doc;
        try {
            JsonNode parsed = raw.length == 0 ? null : mapper.readTree(raw);
            doc = parsed instanceof ObjectNode o ? o : mapper.createObjectNode();
        } catch (IOException e) {
            throw new McpToolException("This sketch's saved content could not be read.");
        }
        return new Snapshot(doc, revisionOf(raw), info.path("type").asInt(1), "EDIT".equals(info.path("permission").asText()),
                info.path("name").asText(""));
    }

    /**
     * Cheap pre-check for tools that do something costly or permanent (render and store a picture) BEFORE the edit: fails
     * fast on a stale revision or a sketch the caller can't edit, so no orphan file is made. {@link #edit} re-checks under the lock.
     */
    public Snapshot requireEditable(String userId, String sketchId, String expectedRevision) {
        Snapshot snap = read(userId, sketchId);
        if (!snap.canEdit()) throw new McpToolException("You only have view access to this sketch.");
        if (!snap.revision().equals(expectedRevision)) {
            throw new McpToolException("This sketch changed since you read it (your revision " + expectedRevision
                    + ", current " + snap.revision() + "). Read it again with get_sketch_outline / list_nodes and redo the edit.");
        }
        return snap;
    }

    public EditResult edit(String userId, String sketchId, String expectedRevision, Mutation mutation) {
        Lock lock = locks[Math.floorMod(sketchId.hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            Snapshot snap = read(userId, sketchId);
            if (!snap.canEdit()) throw new McpToolException("You only have view access to this sketch.");
            if (!snap.revision().equals(expectedRevision)) {
                throw new McpToolException("This sketch changed since you read it (your revision " + expectedRevision
                        + ", current " + snap.revision() + "). Read it again with get_sketch_outline / list_nodes and redo the edit.");
            }
            Object result = mutation.apply(snap.doc(), snap.poster());
            // The editor takes a sketch's title from the document and sends it back on every autosave, so a document
            // without a name would rename the sketch to "Untitled Illustration" the next time it is opened and saved.
            if (snap.doc().path("name").asText("").isBlank() && !snap.name().isBlank()) snap.doc().put("name", snap.name());

            byte[] bytes;
            try {
                bytes = mapper.writeValueAsBytes(snap.doc());
            } catch (IOException e) {
                throw new McpToolException("The edited sketch could not be saved.");
            }
            if (bytes.length > MAX_DOCUMENT_BYTES) throw new McpToolException("The edited sketch would be too large to save.");

            ResponseEntity<?> saved = sketches.syncSceneGraph(userId, sketchId, null, new String(bytes, StandardCharsets.UTF_8));
            if (saved.getStatusCode().isError()) {
                throw new McpToolException(McpProtocol.describe(saved.getStatusCode().value()));
            }
            return new EditResult(revisionOf(bytes), result);
        } finally {
            lock.unlock();
        }
    }

    /**
     * After a rename, brings the saved document's own {@code name} in line, for the same autosave reason as above.
     * Best effort: a sketch with no saved content yet (or none we can edit) has nothing to align.
     */
    public void alignDocumentName(String userId, String sketchId, String name) {
        Lock lock = locks[Math.floorMod(sketchId.hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            Snapshot snap = read(userId, sketchId);
            if (!snap.canEdit() || snap.doc().isEmpty() || name.equals(snap.doc().path("name").asText(null))) return;
            snap.doc().put("name", name);
            byte[] bytes = mapper.writeValueAsBytes(snap.doc());
            sketches.syncSceneGraph(userId, sketchId, null, new String(bytes, StandardCharsets.UTF_8));
        } catch (RuntimeException | IOException e) {
            // The rename itself already succeeded; the document name just lags until the next edit.
        } finally {
            lock.unlock();
        }
    }

    /** Short content hash used as the optimistic-concurrency token. */
    public static String revisionOf(byte[] bytes) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(sha, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode toJson(ResponseEntity<?> response) {
        if (response.getStatusCode().isError()) throw new McpToolException(McpProtocol.describe(response.getStatusCode().value()));
        return mapper.valueToTree(response.getBody());
    }

    /** The scene graph is streamed as a file (or "{}" when empty); read it with a hard size cap. */
    private byte[] readBytes(ResponseEntity<?> response) {
        if (response.getStatusCode().isError()) throw new McpToolException(McpProtocol.describe(response.getStatusCode().value()));
        Object body = response.getBody();
        try {
            if (body instanceof Resource resource) {
                try (InputStream in = resource.getInputStream()) {
                    byte[] bytes = in.readNBytes(MAX_DOCUMENT_BYTES + 1);
                    if (bytes.length > MAX_DOCUMENT_BYTES) throw new McpToolException("This sketch is too large to edit through MCP.");
                    return bytes;
                }
            }
        } catch (IOException e) {
            throw new McpToolException("This sketch's saved content could not be read.");
        }
        return body instanceof String s ? s.getBytes(StandardCharsets.UTF_8) : new byte[0];
    }
}
