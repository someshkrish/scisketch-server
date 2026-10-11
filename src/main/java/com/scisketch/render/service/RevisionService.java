package com.scisketch.render.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.RevisionSource;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchRevision;
import com.scisketch.render.modal.SketchRevisionBase;
import com.scisketch.render.modal.SketchRevisionBaseId;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.SketchRevisionBaseRepository;
import com.scisketch.render.repository.SketchRevisionRepository;
import com.scisketch.render.repository.UsersRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * User-saved revisions of an illustration: a revision is a full copy of the sketch's saved document (all
 * slides), stored as a REVISION file (counted toward the workspace's storage) and private to the user who
 * saved it. Each one remembers the revision the user's working copy was based on ({@code parentId}), so a
 * revision carries the history of the ones it came from; restoring a revision moves that base.
 *
 * <p>Every operation needs EDIT on the sketch and only ever sees the caller's own revisions: another user's
 * id is simply "not found". Used by the editor's REST endpoints and by the MCP revision tools.</p>
 */
@Service
public class RevisionService {

    public static final int MAX_PER_SKETCH = 100;
    public static final int MAX_NAME_LENGTH = 80;
    /** Same ceiling the scene-graph editor enforces on a whole document. */
    static final int MAX_DOCUMENT_BYTES = 8 * 1024 * 1024;
    private static final double BYTES_PER_MB = 1024.0 * 1024.0;
    private static final String ILLUSTRATION_ONLY = "Revisions are available for illustrations.";

    private final SketchRevisionRepository revisions;
    private final SketchRevisionBaseRepository bases;
    private final SketchRepository sketches;
    private final UsersRepository users;
    private final AccessControlService access;
    private final SketchContent sketchContent;
    private final FileService fileService;
    private final SketchFileRefService fileRefs;
    private final StorageQuotaService quota;
    private final EntitlementService entitlements;
    private final CurrentOrgResolver orgResolver;
    private final ObjectMapper mapper;
    /** Writes object keys in sorted order, so two serialisations of the same document give the same bytes. */
    private final ObjectMapper canonicalMapper;
    private final String bucket;

    public RevisionService(SketchRevisionRepository revisions, SketchRevisionBaseRepository bases, SketchRepository sketches,
            UsersRepository users, AccessControlService access, SketchContent sketchContent, FileService fileService,
            SketchFileRefService fileRefs, StorageQuotaService quota, EntitlementService entitlements, CurrentOrgResolver orgResolver, ObjectMapper mapper,
            @Value("${s3.bucket:protein-assets}") String bucket) {
        this.revisions = revisions;
        this.bases = bases;
        this.sketches = sketches;
        this.users = users;
        this.access = access;
        this.sketchContent = sketchContent;
        this.fileService = fileService;
        this.fileRefs = fileRefs;
        this.quota = quota;
        this.entitlements = entitlements;
        this.orgResolver = orgResolver;
        this.mapper = mapper;
        this.canonicalMapper = mapper.copy().configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        this.bucket = bucket;
    }

    /** The caller's revisions of a sketch, newest first, with what they cost and where the working copy came from. */
    public record Listing(List<SketchRevision> revisions, String baseRevisionId, String currentRevisionId, double totalMb, int cap,
            boolean canSetFinal, Boolean liveMatchesFinal) {
    }

    // ---- save -----------------------------------------------------------------------------------------

    /** Snapshots the sketch's saved document as a new revision based on the caller's current base. */
    @Transactional
    public SketchRevision create(String userId, String sketchId, String rawName, RevisionSource source, String sourceLabel) {
        String name = cleanName(rawName);
        Sketch sketch = editableIllustration(userId, sketchId);
        if (revisions.countBySketch_IdAndUser_Id(sketchId, userId) >= MAX_PER_SKETCH) {
            throw new RevisionException(HttpStatus.CONFLICT, "REVISION_LIMIT",
                    "This sketch already has " + MAX_PER_SKETCH + " of your revisions. Delete some to save a new one.");
        }
        FileAsset live = sketchContent.live(sketch).orElseThrow(() -> new RevisionException(HttpStatus.CONFLICT,
                "NOTHING_SAVED", "This sketch has no saved content yet, so there is nothing to snapshot."));
        byte[] bytes = readBytes(live);
        int slideCount = slideCount(bytes);

        Users user = users.findById(userId).orElseThrow(() -> new RevisionException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Please sign in again."));
        String orgId = orgResolver.resolve(userId);
        try {
            quota.requireRoom(entitlements.resolve(user, orgId), orgId, bytes.length / BYTES_PER_MB);
        } catch (ResponseStatusException e) {
            throw new RevisionException(HttpStatus.PAYLOAD_TOO_LARGE, "STORAGE_QUOTA_EXCEEDED",
                    "Your workspace's storage is full, so this revision couldn't be saved. Free some space and try again.");
        }

        String id = UUID.randomUUID().toString();
        FileAsset snapshot = fileService.upload(bucket, "revisions/" + userId + "/" + sketchId + "/" + id + ".json", bytes,
                "application/json", user, FileCategory.REVISION);

        SketchRevision revision = new SketchRevision();
        revision.setId(id);
        revision.setSketch(sketch);
        revision.setUser(user);
        revision.setParentId(currentBase(sketchId, userId));
        revision.setName(name);
        revision.setFile(snapshot);
        revision.setContentHash(contentHash(bytes));
        revision.setSlideCount(slideCount);
        revision.setSource(source);
        revision.setSourceLabel(source == RevisionSource.MCP ? clip(sourceLabel, 120) : null);
        revision = revisions.save(revision);
        bases.save(new SketchRevisionBase(sketchId, userId, id));
        return revision;
    }

    // ---- read -----------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public Listing list(String userId, String sketchId) {
        Sketch sketch = editableIllustration(userId, sketchId);
        List<SketchRevision> own = revisions.findOwn(sketchId, userId);
        double totalMb = own.stream().mapToDouble(r -> r.getFile().getSizeMb()).sum();
        // Which of the user's revisions is identical to the content as it is now (newest first), if any: "you are here".
        String liveHash = own.isEmpty() ? null : sketchContent.live(sketch).map(live -> contentHash(readBytes(live))).orElse(null);
        String baseId = currentBase(sketchId, userId);
        List<String> identical = liveHash == null ? List.of()
                : own.stream().filter(r -> r.getContentHash().equals(liveHash)).map(SketchRevision::getId).toList();
        // Several revisions can hold identical content (saved twice, or restored): the one the working copy is based on is "current".
        String currentRevisionId = baseId != null && identical.contains(baseId) ? baseId : identical.stream().findFirst().orElse(null);
        Boolean liveMatchesFinal = own.stream().filter(SketchRevision::isFinal).findFirst()
                .map(fin -> fin.getContentHash().equals(liveHash)).orElse(null);
        return new Listing(own, baseId, currentRevisionId, totalMb, MAX_PER_SKETCH, isOwner(sketch, userId), liveMatchesFinal);
    }

    @Transactional(readOnly = true)
    public SketchRevision get(String userId, String sketchId, String revisionId) {
        editableIllustration(userId, sketchId);
        return own(userId, sketchId, revisionId);
    }

    /** The revision's saved document, exactly as it was when saved. */
    @Transactional(readOnly = true)
    public byte[] snapshot(String userId, String sketchId, String revisionId) {
        return readBytes(get(userId, sketchId, revisionId).getFile());
    }

    /** The sketch's saved working document as it is now (what "current" means when comparing or drawing). */
    @Transactional(readOnly = true)
    public byte[] liveSnapshot(String userId, String sketchId) {
        Sketch sketch = editableIllustration(userId, sketchId);
        FileAsset live = sketchContent.live(sketch).orElseThrow(() -> new RevisionException(HttpStatus.CONFLICT,
                "NOTHING_SAVED", "This sketch has no saved content yet."));
        return readBytes(live);
    }

    // ---- restore / lineage ----------------------------------------------------------------------------

    /**
     * For the editor: returns the revision's document and makes it the base of the next revision. The editor
     * loads it into its own state and saves it through the normal autosave, so an open tab and the server agree.
     */
    @Transactional
    public byte[] restoreForEditor(String userId, String sketchId, String revisionId) {
        byte[] doc = snapshot(userId, sketchId, revisionId);
        setBase(userId, sketchId, revisionId);
        return doc;
    }

    /** Records that the user's working copy now derives from this revision (after a restore). */
    @Transactional
    public void setBase(String userId, String sketchId, String revisionId) {
        editableIllustration(userId, sketchId);
        own(userId, sketchId, revisionId);
        bases.save(new SketchRevisionBase(sketchId, userId, revisionId));
    }

    /** Where the user's saved revisions stand relative to the current content: the newest one, and the one (if any) identical to it. */
    public record SavedStatus(SketchRevision latest, SketchRevision currentSavedAs) {
    }

    /**
     * Whether the sketch's current content is already saved as one of the caller's revisions: the newest revision that holds exactly
     * this content (see {@link #contentHash}). Used to warn before a restore would overwrite unsaved work, and to remind an agent that
     * finished editing to save a revision.
     */
    @Transactional(readOnly = true)
    public SavedStatus savedStatus(String userId, String sketchId) {
        Sketch sketch = editableIllustration(userId, sketchId);
        String liveHash = sketchContent.live(sketch).map(live -> contentHash(readBytes(live))).orElse(null);
        return new SavedStatus(
                revisions.findFirstBySketch_IdAndUser_IdOrderByCreatedAtDesc(sketchId, userId).orElse(null),
                liveHash == null ? null : revisions.findFirstBySketch_IdAndUser_IdAndContentHashOrderByCreatedAtDesc(sketchId, userId, liveHash).orElse(null));
    }

    // ---- the final revision ------------------------------------------------------------------------------

    /**
     * Makes one of the owner's revisions THE final revision of the sketch (or, with a null id, clears it). What
     * people who can only view the sketch see, and what publishing takes, is then that revision instead of the
     * working document. Only the sketch's owner can: it decides what everyone else sees. A sketch has at most one.
     *
     * @return the new final revision, or null when it was cleared
     */
    @Transactional
    public SketchRevision setFinal(String userId, String sketchId, String revisionId) {
        Sketch sketch = editableIllustration(userId, sketchId);
        if (!isOwner(sketch, userId)) {
            throw new RevisionException(HttpStatus.FORBIDDEN, "OWNER_ONLY", "Only the sketch's owner can choose its final revision.");
        }
        SketchRevision target = revisionId == null ? null : own(userId, sketchId, revisionId);
        revisions.clearFinal(sketchId);
        if (target != null) {
            target = own(userId, sketchId, revisionId);   // the bulk update above detached it; load it again
            target.setFinal(true);
            target = revisions.save(target);
        }
        keepFilesReadable(sketch, userId);
        return target;
    }

    /** The final revision's document, parsed, or null if the sketch has none. Used to keep its files readable on every save. */
    @Transactional(readOnly = true)
    public Object finalDocument(String sketchId) {
        return revisions.findFinal(sketchId).map(r -> parseDocument(readBytes(r.getFile()))).orElse(null);
    }

    /**
     * People who view the sketch load the final revision's document, so the files it points at must stay readable
     * to them (sketch_file_refs) even after the working document stops using them.
     */
    private void keepFilesReadable(Sketch sketch, String ownerId) {
        List<Object> documents = new ArrayList<>();
        sketchContent.live(sketch).ifPresent(live -> documents.add(parseDocument(readBytes(live))));
        revisions.findFinal(sketch.getId()).ifPresent(fin -> documents.add(parseDocument(readBytes(fin.getFile()))));
        if (!documents.isEmpty()) fileRefs.syncRefs(sketch.getId(), ownerId, documents);
    }

    private Object parseDocument(byte[] bytes) {
        try {
            return mapper.readValue(bytes, Object.class);
        } catch (IOException e) {
            throw new RevisionException(HttpStatus.BAD_GATEWAY, "READ_FAILED", "A saved document could not be read.");
        }
    }

    private static boolean isOwner(Sketch sketch, String userId) {
        return sketch.getOwner().getId().equals(userId);
    }

    // ---- rename / delete ------------------------------------------------------------------------------

    @Transactional
    public SketchRevision rename(String userId, String sketchId, String revisionId, String rawName) {
        String name = cleanName(rawName);
        SketchRevision revision = get(userId, sketchId, revisionId);
        revision.setName(name);
        return revisions.save(revision);
    }

    /** Result of a bulk delete: what went and what was left alone, with a code for each. */
    public record BulkDelete(List<String> deleted, List<Skipped> skipped) {
        public record Skipped(String id, String code) {
        }
    }

    @Transactional
    public void delete(String userId, String sketchId, String revisionId) {
        editableIllustration(userId, sketchId);
        SketchRevision revision = own(userId, sketchId, revisionId);
        if (revision.isFinal()) {
            throw new RevisionException(HttpStatus.CONFLICT, "REVISION_IS_FINAL",
                    "This is the final revision. Clear it as final before deleting it.");
        }
        remove(revision);
    }

    @Transactional
    public BulkDelete deleteMany(String userId, String sketchId, List<String> ids) {
        editableIllustration(userId, sketchId);
        List<String> deleted = new ArrayList<>();
        List<BulkDelete.Skipped> skipped = new ArrayList<>();
        Set<String> unique = new LinkedHashSet<>(ids);
        for (String id : unique) {
            SketchRevision revision = revisions.findOwnById(id, sketchId, userId).orElse(null);
            if (revision == null) {
                skipped.add(new BulkDelete.Skipped(id, "NOT_FOUND"));
            } else if (revision.isFinal()) {
                skipped.add(new BulkDelete.Skipped(id, "REVISION_IS_FINAL"));
            } else {
                remove(revision);
                deleted.add(id);
            }
        }
        return new BulkDelete(deleted, skipped);
    }

    /** Removes one revision: its children and the base pointers move to its parent, then the row and its snapshot go. */
    private void remove(SketchRevision revision) {
        String fileId = revision.getFile().getId();
        revisions.reparent(revision.getId(), revision.getParentId());
        bases.repoint(revision.getId(), revision.getParentId());
        revisions.delete(revision);
        revisions.flush();
        fileService.delete(fileId);
    }

    /** Snapshot file ids of every revision of a sketch (any user): captured before the sketch is deleted. */
    @Transactional(readOnly = true)
    public List<String> snapshotFileIds(String sketchId) {
        return revisions.findFileIdsBySketchId(sketchId);
    }

    // ---- helpers --------------------------------------------------------------------------------------

    private Sketch editableIllustration(String userId, String sketchId) {
        access.requireAccess(ResourceType.SKETCH, sketchId, userId, AccessLevel.EDIT);
        Sketch sketch = sketches.findById(sketchId)
                .orElseThrow(() -> new RevisionException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Sketch not found."));
        if (sketch.getType() == null || sketch.getType() != 1) {
            throw new RevisionException(HttpStatus.BAD_REQUEST, "NOT_AN_ILLUSTRATION", ILLUSTRATION_ONLY);
        }
        return sketch;
    }

    private SketchRevision own(String userId, String sketchId, String revisionId) {
        return revisions.findOwnById(revisionId, sketchId, userId)
                .orElseThrow(() -> new RevisionException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Revision not found."));
    }

    /** The user's current base, or null if they have none or it no longer exists. */
    private String currentBase(String sketchId, String userId) {
        return bases.findById(new SketchRevisionBaseId(sketchId, userId))
                .map(SketchRevisionBase::getRevisionId)
                .filter(id -> id != null && revisions.existsById(id))
                .orElse(null);
    }

    private byte[] readBytes(FileAsset file) {
        try (InputStream in = fileService.download(file.getId())) {
            byte[] bytes = in.readNBytes(MAX_DOCUMENT_BYTES + 1);
            if (bytes.length > MAX_DOCUMENT_BYTES) {
                throw new RevisionException(HttpStatus.PAYLOAD_TOO_LARGE, "DOCUMENT_TOO_LARGE", "This sketch is too large to snapshot.");
            }
            return bytes;
        } catch (IOException e) {
            throw new RevisionException(HttpStatus.BAD_GATEWAY, "READ_FAILED", "The saved content could not be read.");
        }
    }

    private int slideCount(byte[] doc) {
        try {
            JsonNode layers = mapper.readTree(doc).path("layers");
            if (!layers.isArray()) {
                throw new RevisionException(HttpStatus.CONFLICT, "NOTHING_SAVED", "This sketch has no slides saved yet.");
            }
            return layers.size();
        } catch (IOException e) {
            throw new RevisionException(HttpStatus.CONFLICT, "NOTHING_SAVED", "This sketch's saved content could not be read.");
        }
    }

    /** Trimmed, 1-80 characters, no control characters. */
    static String cleanName(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty()) {
            throw new RevisionException(HttpStatus.BAD_REQUEST, "NAME_REQUIRED", "Give the revision a name.");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new RevisionException(HttpStatus.BAD_REQUEST, "NAME_TOO_LONG", "A revision name can be at most " + MAX_NAME_LENGTH + " characters.");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new RevisionException(HttpStatus.BAD_REQUEST, "NAME_INVALID", "A revision name can't contain control characters.");
        }
        return name;
    }

    private static String clip(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    /**
     * Identifies a document's CONTENT: the SHA-256 of its JSON with object keys sorted and the document's own name left out. The same
     * drawing serialised by the editor, by the MCP server or after a rename therefore hashes the same, so "this revision equals the
     * current content" does not depend on whitespace, key order or number formatting.
     */
    String contentHash(byte[] document) {
        try {
            Object tree = mapper.readValue(document, Object.class);
            if (tree instanceof java.util.Map<?, ?> top) {
                @SuppressWarnings("unchecked") java.util.Map<String, Object> m = (java.util.Map<String, Object>) top;
                m.remove("name");
            }
            return sha256(canonicalMapper.writeValueAsBytes(tree));
        } catch (IOException e) {
            return sha256(document);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
