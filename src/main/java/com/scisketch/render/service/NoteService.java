package com.scisketch.render.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.modal.Note;
import com.scisketch.render.modal.NoteKind;
import com.scisketch.render.modal.NoteNotebook;
import com.scisketch.render.modal.NoteSource;
import com.scisketch.render.modal.NotebookNote;
import com.scisketch.render.modal.NotebookNoteId;
import com.scisketch.render.modal.SketchNoteRef;
import com.scisketch.render.repository.NoteNotebookRepository;
import com.scisketch.render.repository.NoteRepository;
import com.scisketch.render.repository.NotebookNoteRepository;
import com.scisketch.render.repository.SketchNoteRefRepository;
import com.scisketch.render.repository.UsersRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Notes: what a scientist collects for a figure, and the notebooks that group it. One service so the web app, the
 * browser extension (REST) and agents (MCP) all follow the same rules: private to the owner, bounded sizes,
 * de-duplicated and idempotent capture, text cleaned on the way in, citation snapshots for sketches.
 */
@Service
public class NoteService {
    public static final int MAX_BODY_CHARS = 200_000;
    public static final int MAX_NOTES_PER_USER = 5_000;
    public static final int MAX_NOTEBOOKS_PER_USER = 200;
    static final int MAX_TITLE = 300;
    static final int MAX_WHY = 300;
    static final int MAX_SUMMARY = 1_000;
    static final int MAX_NOTEBOOK_NAME = 100;
    static final int MAX_META_CHARS = 8_000;

    private static final Set<String> META_KEYS = Set.of("doi", "pmid", "authors", "journal", "year", "published", "site", "siteName",
            "byline", "aiProduct", "model", "conversationUrl", "citations", "pageTitle", "pages", "textTruncated", "filename");

    private final NoteRepository notes;
    private final NoteNotebookRepository notebooks;
    private final NotebookNoteRepository memberships;
    private final SketchNoteRefRepository refs;
    private final FileService files;
    private final AccessControlService access;
    private final EntityManager em;
    private final ObjectMapper mapper;
    private final UsersRepository users;
    private final StorageQuotaService quota;
    private final EntitlementService entitlements;
    private final String bucket;
    private final int imageMaxBytes;
    private final int pdfMaxBytes;
    private final PlatformRenderClient platform;

    public NoteService(NoteRepository notes, NoteNotebookRepository notebooks, NotebookNoteRepository memberships,
            SketchNoteRefRepository refs, FileService files, AccessControlService access, EntityManager em, ObjectMapper mapper,
            UsersRepository users, StorageQuotaService quota, EntitlementService entitlements,
            PlatformRenderClient platform, @Value("${s3.bucket:protein-assets}") String bucket, @Value("${notes.image-max-mb:10}") int imageMaxMb,
            @Value("${notes.pdf-max-mb:20}") int pdfMaxMb) {
        this.notes = notes;
        this.notebooks = notebooks;
        this.memberships = memberships;
        this.refs = refs;
        this.files = files;
        this.access = access;
        this.em = em;
        this.mapper = mapper;
        this.users = users;
        this.quota = quota;
        this.entitlements = entitlements;
        this.bucket = bucket;
        this.imageMaxBytes = imageMaxMb * 1024 * 1024;
        this.pdfMaxBytes = pdfMaxMb * 1024 * 1024;
        this.platform = platform;
    }

    // ---------------------------------------------------------------- inputs and results

    /** Everything a caller may say about a new note. Nulls mean "not given". */
    public record CaptureInput(String kind, String title, String bodyMd, String sourceUrl, Map<String, Object> sourceMeta,
            String whySaved, List<String> tags, List<String> notebookIds, NoteSource capturedVia, Boolean verbatim,
            String clientCaptureId, String fileId) {
    }

    public record CaptureResult(Note note, boolean created) {
    }

    /** Changes to a note. Null leaves a field alone; an empty string clears it. */
    public record NotePatch(String title, String bodyMd, String whySaved, String summary, List<String> tags, Boolean pinned) {
    }

    public record ListFilter(String notebookId, boolean inbox, String kind, String tag, String q) {
    }

    public record Page(List<Note> items, long total) {
    }

    public record NotebookList(List<NoteNotebook> notebooks, Map<String, Long> counts, long inboxCount, long totalCount) {
    }

    public record SourceRef(String noteId, String slideId) {
    }

    // ---------------------------------------------------------------- capture

    @Transactional
    public CaptureResult capture(String userId, String orgId, CaptureInput in) {
        return captureInternal(userId, orgId, in, null);
    }

    /** {@code forcedHash} replaces the usual content hash (an uploaded image is identified by its bytes, not by a file id). */
    private CaptureResult captureInternal(String userId, String orgId, CaptureInput in, String forcedHash) {
        NoteKind kind = parseKind(in.kind());
        String clientId = NoteText.cleanClip(in.clientCaptureId(), 64);
        if (clientId != null && !clientId.isEmpty()) {
            var again = notes.findByUserIdAndClientCaptureId(userId, clientId);
            if (again.isPresent()) {
                addToNotebooks(userId, again.get(), in.notebookIds());
                return new CaptureResult(again.get(), false);
            }
        } else {
            clientId = null;
        }

        String body = NoteText.clean(in.bodyMd());
        if (body != null && body.length() > MAX_BODY_CHARS) {
            throw new NoteException(HttpStatus.PAYLOAD_TOO_LARGE, "too_large", "A note can hold at most " + MAX_BODY_CHARS + " characters of text.");
        }
        if (body != null && body.isEmpty()) body = null;
        String url = NoteText.canonicalUrl(in.sourceUrl());
        String title = NoteText.cleanClip(in.title(), MAX_TITLE);
        String fileId = in.fileId() == null || in.fileId().isBlank() ? null : in.fileId().strip();

        if (kind == NoteKind.IMAGE) {
            if (fileId == null) throw NoteException.invalid("invalid", "An image note needs one of your uploaded images.");
            requireOwnImage(userId, fileId);
        } else if (kind == NoteKind.FILE) {
            if (fileId == null) throw NoteException.invalid("invalid", "A file note needs a PDF. Use the PDF upload.");
            requireOwnPdf(userId, fileId);
        } else if (fileId != null) {
            throw NoteException.invalid("invalid", "Only image and PDF notes can point at a file.");
        }
        if (kind == NoteKind.LINK && url == null) throw NoteException.invalid("invalid", "A link note needs a link.");
        if (body == null && url == null && fileId == null && (title == null || title.isEmpty())) {
            throw NoteException.invalid("invalid", "There is nothing to save: give some text, a link, an image or a title.");
        }
        if (title == null || title.isEmpty()) title = deriveTitle(body, url);

        String hash = forcedHash != null ? forcedHash
                : NoteText.hash(kind.name(), url, fileId, NoteText.normalisedForHash(body), body == null && url == null && fileId == null ? title : "");
        var existing = notes.findByUserIdAndContentHash(userId, hash);
        if (existing.isPresent()) {
            addToNotebooks(userId, existing.get(), in.notebookIds());
            return new CaptureResult(existing.get(), false);
        }
        if (notes.countByUserId(userId) >= MAX_NOTES_PER_USER) {
            throw new NoteException(HttpStatus.CONFLICT, "limit_notes", "You have reached the limit of " + MAX_NOTES_PER_USER + " notes. Delete some first.");
        }
        List<NoteNotebook> targets = requireNotebooks(userId, in.notebookIds());

        Note n = new Note();
        n.setUserId(userId);
        n.setOrgId(orgId);
        n.setKind(kind);
        n.setTitle(title);
        n.setBodyMd(body);
        n.setExcerpt(NoteText.excerpt(body != null ? body : (url != null ? url : title)));
        n.setWhySaved(NoteText.cleanClip(in.whySaved(), MAX_WHY));
        n.setSourceUrl(url);
        n.setSourceDomain(NoteText.domainOf(url));
        n.setSourceMeta(cleanMeta(in.sourceMeta()));
        n.setFileId(fileId);
        n.setCapturedVia(in.capturedVia() == null ? NoteSource.WEB_APP : in.capturedVia());
        n.setVerbatim(in.verbatim() == null || in.verbatim());
        n.setClientCaptureId(clientId);
        n.setContentHash(hash);
        n.setTagList(NoteText.cleanTags(in.tags()));
        n = notes.save(n);
        for (NoteNotebook nb : targets) link(nb, n);
        return new CaptureResult(n, true);
    }

    // ---------------------------------------------------------------- image capture

    /** Pictures a note may hold. SVG is refused on purpose: it can carry script. */
    private enum ImageType {
        PNG("image/png", "png"), JPEG("image/jpeg", "jpg"), GIF("image/gif", "gif"), WEBP("image/webp", "webp");

        final String contentType;
        final String extension;

        ImageType(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }
    }

    /** What the bytes ARE (their first few bytes), never what the client says they are; null if it is not a supported picture. */
    private static ImageType sniff(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) return ImageType.PNG;
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return ImageType.JPEG;
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8' && (b[4] == '7' || b[4] == '9') && b[5] == 'a') return ImageType.GIF;
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return ImageType.WEBP;
        return null;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Saves a picture (a screenshot pasted from the clipboard, or a file) as a note. The picture is stored as one of the
     * user's own uploads, so it also shows in the editor's Uploads panel and counts toward their storage, and the note
     * points at it. Retrying with the same {@code clientCaptureId}, or sending the same picture again, returns the note
     * that already exists without storing it twice. Everything is checked BEFORE anything is stored.
     */
    @Transactional
    public CaptureResult captureImage(String userId, String orgId, byte[] bytes, CaptureInput in) {
        if (bytes == null || bytes.length == 0) throw NoteException.invalid("invalid", "No image was sent.");
        if (bytes.length > imageMaxBytes) {
            throw new NoteException(HttpStatus.PAYLOAD_TOO_LARGE, "image_too_large", "An image can be at most " + (imageMaxBytes / (1024 * 1024)) + " MB.");
        }
        ImageType type = sniff(bytes);
        if (type == null) {
            throw NoteException.invalid("unsupported_image", "Only PNG, JPEG, GIF and WebP images can be saved.");
        }
        String clientId = NoteText.cleanClip(in.clientCaptureId(), 64);
        if (clientId != null && !clientId.isEmpty()) {
            var again = notes.findByUserIdAndClientCaptureId(userId, clientId);
            if (again.isPresent()) {
                addToNotebooks(userId, again.get(), in.notebookIds());
                return new CaptureResult(again.get(), false);
            }
        }
        String hash = NoteText.hash(NoteKind.IMAGE.name(), "bytes", sha256Hex(bytes));
        var same = notes.findByUserIdAndContentHash(userId, hash);
        if (same.isPresent()) {
            addToNotebooks(userId, same.get(), in.notebookIds());
            return new CaptureResult(same.get(), false);
        }
        requireNotebooks(userId, in.notebookIds());
        if (notes.countByUserId(userId) >= MAX_NOTES_PER_USER) {
            throw new NoteException(HttpStatus.CONFLICT, "limit_notes", "You have reached the limit of " + MAX_NOTES_PER_USER + " notes. Delete some first.");
        }
        Users user = users.findById(userId).orElseThrow(() -> new NoteException(HttpStatus.UNAUTHORIZED, "unauthorized", "Please sign in again."));
        try {
            quota.requireRoom(entitlements.resolve(user, orgId), orgId, bytes.length / (1024.0 * 1024.0));
        } catch (ResponseStatusException e) {
            throw new NoteException(HttpStatus.PAYLOAD_TOO_LARGE, "storage_full", "Your workspace's storage is full, so this image could not be saved.");
        }

        FileAsset stored = files.upload(bucket, "uploads/" + userId + "/" + UUID.randomUUID() + "." + type.extension, bytes, type.contentType, user, FileCategory.UPLOAD);
        try {
            String title = in.title() == null || in.title().isBlank() ? "Image " + LocalDate.now() : in.title();
            return captureInternal(userId, orgId, new CaptureInput("IMAGE", title, null, in.sourceUrl(), in.sourceMeta(), in.whySaved(), in.tags(),
                    in.notebookIds(), in.capturedVia(), true, clientId, stored.getId()), hash);
        } catch (RuntimeException e) {
            files.delete(stored.getId());   // do not leave a stored picture that no note points at
            throw e;
        }
    }

    // ---------------------------------------------------------------- PDF capture

    /**
     * Saves a PDF as a note: the file is stored (category NOTE_FILE, counts toward the user's storage, readable only by them) and its text is
     * extracted on the platform so an assistant can read and cite it. The note's title is the given one, else the PDF's own title, else its file
     * name. A PDF with no text (a scan) is still saved, with an empty body. Nothing is stored unless the PDF was read successfully; retrying with
     * the same {@code clientCaptureId}, or sending the same file again, returns the existing note.
     */
    @Transactional
    public CaptureResult capturePdf(String userId, String orgId, byte[] bytes, String filename, CaptureInput in) {
        if (bytes == null || bytes.length == 0) throw NoteException.invalid("invalid", "No PDF was sent.");
        if (bytes.length > pdfMaxBytes) {
            throw new NoteException(HttpStatus.PAYLOAD_TOO_LARGE, "pdf_too_large", "A PDF can be at most " + (pdfMaxBytes / (1024 * 1024)) + " MB.");
        }
        if (!isPdf(bytes)) throw NoteException.invalid("unsupported_pdf", "That file is not a PDF.");
        String clientId = NoteText.cleanClip(in.clientCaptureId(), 64);
        if (clientId != null && !clientId.isEmpty()) {
            var again = notes.findByUserIdAndClientCaptureId(userId, clientId);
            if (again.isPresent()) {
                addToNotebooks(userId, again.get(), in.notebookIds());
                return new CaptureResult(again.get(), false);
            }
        }
        String hash = NoteText.hash(NoteKind.FILE.name(), "bytes", sha256Hex(bytes));
        var same = notes.findByUserIdAndContentHash(userId, hash);
        if (same.isPresent()) {
            addToNotebooks(userId, same.get(), in.notebookIds());
            return new CaptureResult(same.get(), false);
        }
        requireNotebooks(userId, in.notebookIds());
        if (notes.countByUserId(userId) >= MAX_NOTES_PER_USER) {
            throw new NoteException(HttpStatus.CONFLICT, "limit_notes", "You have reached the limit of " + MAX_NOTES_PER_USER + " notes. Delete some first.");
        }
        Users user = users.findById(userId).orElseThrow(() -> new NoteException(HttpStatus.UNAUTHORIZED, "unauthorized", "Please sign in again."));
        try {
            quota.requireRoom(entitlements.resolve(user, orgId), orgId, bytes.length / (1024.0 * 1024.0));
        } catch (ResponseStatusException e) {
            throw new NoteException(HttpStatus.PAYLOAD_TOO_LARGE, "storage_full", "Your workspace's storage is full, so this PDF could not be saved.");
        }

        PlatformRenderClient.PdfText read;
        try {
            read = platform.extractPdfText(bytes);
        } catch (PlatformRenderClient.PdfRejected e) {
            throw NoteException.invalid("unreadable_pdf", e.getMessage());
        } catch (ResponseStatusException e) {
            throw new NoteException(HttpStatus.SERVICE_UNAVAILABLE, "pdf_unavailable", "PDFs cannot be read right now. Please try again in a moment.");
        }
        String text = read.text() == null ? "" : read.text();
        if (text.length() > MAX_BODY_CHARS) text = text.substring(0, MAX_BODY_CHARS);

        String cleanName = NoteText.cleanClip(filename == null ? null : filename.replaceAll("(?i)\\.pdf$", ""), MAX_TITLE);
        String title = firstNonBlank(NoteText.cleanClip(in.title(), MAX_TITLE), NoteText.cleanClip(read.title(), MAX_TITLE), cleanName, "PDF " + LocalDate.now());
        Map<String, Object> meta = new LinkedHashMap<>();
        if (in.sourceMeta() != null) meta.putAll(in.sourceMeta());
        meta.put("pages", read.pages());
        if (read.truncated() || read.text().length() > MAX_BODY_CHARS) meta.put("textTruncated", true);
        if (filename != null && !filename.isBlank()) meta.put("filename", NoteText.cleanClip(filename, 200));

        FileAsset stored = files.upload(bucket, "notes/" + userId + "/" + UUID.randomUUID() + ".pdf", bytes, "application/pdf", user, FileCategory.NOTE_FILE);
        try {
            return captureInternal(userId, orgId, new CaptureInput("FILE", title, text, in.sourceUrl(), meta, in.whySaved(), in.tags(),
                    in.notebookIds(), in.capturedVia(), true, clientId, stored.getId()), hash);
        } catch (RuntimeException e) {
            files.delete(stored.getId());   // do not leave a stored PDF that no note points at
            throw e;
        }
    }

    private static boolean isPdf(byte[] b) {
        int i = 0;
        while (i < b.length && i < 1024 && (b[i] == ' ' || b[i] == '\n' || b[i] == '\r' || b[i] == '\t')) i++;
        return b.length - i >= 5 && b[i] == '%' && b[i + 1] == 'P' && b[i + 2] == 'D' && b[i + 3] == 'F' && b[i + 4] == '-';
    }

    private static String firstNonBlank(String... options) {
        for (String o : options) if (o != null && !o.isBlank()) return o;
        return null;
    }

    private void requireOwnPdf(String userId, String fileId) {
        FileAsset f;
        try {
            f = files.requireOwned(fileId, userId);
        } catch (RuntimeException e) {
            throw NoteException.notFound("file_not_found", "That file does not exist.");
        }
        if (f.getCategory() != FileCategory.NOTE_FILE || !"application/pdf".equalsIgnoreCase(f.getContentType())) {
            throw NoteException.invalid("invalid", "That file is not a PDF saved for a note.");
        }
    }

    // ---------------------------------------------------------------- reading

    @Transactional(readOnly = true)
    public Note get(String userId, String noteId) {
        return notes.findByIdAndUserId(noteId, userId).orElseThrow(() -> NoteException.notFound("not_found", "That note does not exist."));
    }

    /** The notebooks each given note is in: noteId -> notebook ids. */
    @Transactional(readOnly = true)
    public Map<String, List<String>> notebookIdsFor(Collection<String> noteIds) {
        Map<String, List<String>> out = new HashMap<>();
        if (noteIds.isEmpty()) return out;
        for (NotebookNote nn : memberships.findByIdNoteIdIn(noteIds)) {
            out.computeIfAbsent(nn.getId().getNoteId(), k -> new ArrayList<>()).add(nn.getId().getNotebookId());
        }
        return out;
    }

    /** Lists and searches the user's notes: pinned first, then newest first. {@code page} is 0-based. */
    @Transactional(readOnly = true)
    public Page list(String userId, ListFilter f, int page, int size) {
        int pageSize = Math.max(1, Math.min(size, 100));
        return listAt(userId, f, Math.max(0, page) * pageSize, pageSize);
    }

    /** Same as {@link #list} but addressed by how many notes to skip (agents page this way). */
    @Transactional(readOnly = true)
    public Page listAt(String userId, ListFilter f, int offset, int limit) {
        int pageSize = Math.max(1, Math.min(limit, 100));
        StringBuilder where = new StringBuilder(" where n.user_id = :uid");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("uid", userId);
        if (f.inbox()) {
            where.append(" and not exists (select 1 from notebook_notes nn where nn.note_id = n.id)");
        } else if (f.notebookId() != null && !f.notebookId().isBlank()) {
            requireNotebook(userId, f.notebookId());
            where.append(" and exists (select 1 from notebook_notes nn where nn.note_id = n.id and nn.notebook_id = :nb)");
            params.put("nb", f.notebookId());
        }
        if (f.kind() != null && !f.kind().isBlank()) {
            where.append(" and n.kind = :kind");
            params.put("kind", parseKind(f.kind()).name());
        }
        if (f.tag() != null && !f.tag().isBlank()) {
            where.append(" and (',' || n.tags || ',') like :tag");
            params.put("tag", "%," + NoteText.cleanClip(f.tag(), NoteText.MAX_TAG_LENGTH).toLowerCase(Locale.ROOT).replace("%", "").replace("_", "") + ",%");
        }
        String q = NoteText.cleanClip(f.q(), 200);
        if (q != null && !q.isEmpty()) {
            where.append(" and (n.tsv @@ plainto_tsquery('simple', :q) or lower(n.title) like :like escape '\\' or lower(n.why_saved) like :like escape '\\')");
            params.put("q", q);
            params.put("like", "%" + q.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        Query count = em.createNativeQuery("select count(*) from notes n" + where);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();

        Query select = em.createNativeQuery("select n.id, n.user_id, n.org_id, n.kind, n.title, n.body_md, n.excerpt, n.summary, n.why_saved, "
                + "n.source_url, n.source_domain, n.source_meta, n.file_id, n.captured_via, n.verbatim, n.client_capture_id, n.content_hash, "
                + "n.pinned, n.tags, n.created_at, n.updated_at from notes n" + where + " order by n.pinned desc, n.created_at desc, n.id", Note.class);
        params.forEach(select::setParameter);
        select.setFirstResult(Math.max(0, offset));
        select.setMaxResults(pageSize);
        @SuppressWarnings("unchecked")
        List<Note> items = select.getResultList();
        return new Page(items, total);
    }

    @Transactional(readOnly = true)
    public NotebookList listNotebooks(String userId) {
        List<NoteNotebook> all = notebooks.findByUserIdAndArchivedFalseOrderByNameAsc(userId);
        Map<String, Long> counts = new HashMap<>();
        if (!all.isEmpty()) {
            for (Object[] row : memberships.countPerNotebook(all.stream().map(NoteNotebook::getId).toList())) {
                counts.put((String) row[0], ((Number) row[1]).longValue());
            }
        }
        return new NotebookList(all, counts, notes.countInbox(userId), notes.countByUserId(userId));
    }

    @Transactional(readOnly = true)
    public NoteNotebook getNotebook(String userId, String notebookId) {
        return requireNotebook(userId, notebookId);
    }

    // ---------------------------------------------------------------- changing

    @Transactional
    public Note update(String userId, String noteId, NotePatch p) {
        Note n = get(userId, noteId);
        if (p.title() != null) {
            String t = NoteText.cleanClip(p.title(), MAX_TITLE);
            n.setTitle(t == null || t.isEmpty() ? deriveTitle(n.getBodyMd(), n.getSourceUrl()) : t);
        }
        if (p.bodyMd() != null) {
            String body = NoteText.clean(p.bodyMd());
            if (body != null && body.length() > MAX_BODY_CHARS) {
                throw new NoteException(HttpStatus.PAYLOAD_TOO_LARGE, "too_large", "A note can hold at most " + MAX_BODY_CHARS + " characters of text.");
            }
            n.setBodyMd(body == null || body.isEmpty() ? null : body);
            n.setExcerpt(NoteText.excerpt(n.getBodyMd() != null ? n.getBodyMd() : (n.getSourceUrl() != null ? n.getSourceUrl() : n.getTitle())));
            String hash = NoteText.hash(n.getKind().name(), n.getSourceUrl(), n.getFileId(), NoteText.normalisedForHash(n.getBodyMd()),
                    n.getBodyMd() == null && n.getSourceUrl() == null && n.getFileId() == null ? n.getTitle() : "");
            var clash = notes.findByUserIdAndContentHash(userId, hash);
            if (clash.isPresent() && !clash.get().getId().equals(n.getId())) {
                throw new NoteException(HttpStatus.CONFLICT, "duplicate", "You already have a note with exactly this content.");
            }
            n.setContentHash(hash);
            // An edit by a person (or agent) makes the text theirs: it is no longer a copy of what was captured.
            n.setVerbatim(false);
        }
        if (p.whySaved() != null) n.setWhySaved(NoteText.cleanClip(p.whySaved(), MAX_WHY));
        if (p.summary() != null) n.setSummary(NoteText.cleanClip(p.summary(), MAX_SUMMARY));
        if (p.tags() != null) n.setTagList(NoteText.cleanTags(p.tags()));
        if (p.pinned() != null) n.setPinned(p.pinned());
        return notes.save(n);
    }

    @Transactional
    public void delete(String userId, String noteId) {
        Note n = get(userId, noteId);
        String pdfId = n.getKind() == NoteKind.FILE ? n.getFileId() : null;
        notes.delete(n);
        notes.flush();
        // A PDF belongs to its note alone (unlike a picture, which is one of the user's uploads): it goes with the note.
        if (pdfId != null) {
            try {
                files.delete(pdfId);
            } catch (RuntimeException ignored) {
                // the note is gone; a leftover file is cleaned up with the account, never worth failing the delete
            }
        }
    }

    @Transactional
    public NoteNotebook createNotebook(String userId, String orgId, String name, String description, String color) {
        String clean = NoteText.cleanClip(name, MAX_NOTEBOOK_NAME);
        if (clean == null || clean.isEmpty()) throw NoteException.invalid("invalid", "A notebook needs a name.");
        if (notebooks.countByUserId(userId) >= MAX_NOTEBOOKS_PER_USER) {
            throw new NoteException(HttpStatus.CONFLICT, "limit_notebooks", "You have reached the limit of " + MAX_NOTEBOOKS_PER_USER + " notebooks.");
        }
        if (notebooks.findByUserIdAndNameIgnoreCase(userId, clean).isPresent()) {
            throw new NoteException(HttpStatus.CONFLICT, "duplicate_name", "You already have a notebook called \"" + clean + "\".");
        }
        NoteNotebook nb = new NoteNotebook();
        nb.setUserId(userId);
        nb.setOrgId(orgId);
        nb.setName(clean);
        nb.setDescription(NoteText.cleanClip(description, 500));
        nb.setColor(cleanColor(color));
        return notebooks.save(nb);
    }

    @Transactional
    public NoteNotebook updateNotebook(String userId, String notebookId, String name, String description, String color) {
        NoteNotebook nb = requireNotebook(userId, notebookId);
        if (name != null) {
            String clean = NoteText.cleanClip(name, MAX_NOTEBOOK_NAME);
            if (clean == null || clean.isEmpty()) throw NoteException.invalid("invalid", "A notebook needs a name.");
            var clash = notebooks.findByUserIdAndNameIgnoreCase(userId, clean);
            if (clash.isPresent() && !clash.get().getId().equals(nb.getId())) {
                throw new NoteException(HttpStatus.CONFLICT, "duplicate_name", "You already have a notebook called \"" + clean + "\".");
            }
            nb.setName(clean);
        }
        if (description != null) nb.setDescription(NoteText.cleanClip(description, 500));
        if (color != null) nb.setColor(cleanColor(color));
        return notebooks.save(nb);
    }

    /** Deletes the notebook only. Its notes stay and go back to the Inbox (or stay in their other notebooks). */
    @Transactional
    public void deleteNotebook(String userId, String notebookId) {
        notebooks.delete(requireNotebook(userId, notebookId));
    }

    @Transactional
    public void addToNotebook(String userId, String notebookId, String noteId) {
        NoteNotebook nb = requireNotebook(userId, notebookId);
        link(nb, get(userId, noteId));
    }

    @Transactional
    public void removeFromNotebook(String userId, String notebookId, String noteId) {
        requireNotebook(userId, notebookId);
        get(userId, noteId);
        NotebookNoteId id = new NotebookNoteId(notebookId, noteId);
        if (memberships.existsById(id)) memberships.deleteById(id);
    }

    // ---------------------------------------------------------------- sketches

    /**
     * Records that notes fed a sketch (optionally a slide), with a frozen citation for each. The caller must be able to
     * edit the sketch and must own every note. Anyone else who can see the sketch gets the citation, never the note.
     */
    @Transactional
    public List<SketchNoteRef> linkSources(String userId, String sketchId, List<SourceRef> sources) {
        if (!access.resolveSketchAccess(sketchId, userId).atLeast(AccessLevel.EDIT)) {
            throw NoteException.notFound("sketch_not_found", "That sketch does not exist or you cannot edit it.");
        }
        if (sources == null || sources.isEmpty()) throw NoteException.invalid("invalid", "Give at least one note.");
        if (sources.size() > 50) throw NoteException.invalid("invalid", "At most 50 sources at a time.");
        List<SketchNoteRef> out = new ArrayList<>();
        for (SourceRef s : sources) {
            Note n = get(userId, s.noteId());
            String slide = s.slideId() == null || s.slideId().isBlank() ? null : NoteText.cleanClip(s.slideId(), 100);
            var existing = refs.findBySketchIdAndSlideIdAndNoteId(sketchId, slide, n.getId());
            out.add(existing.orElseGet(() -> refs.save(new SketchNoteRef(sketchId, n.getId(), slide, citationJson(n), userId))));
        }
        return out;
    }

    /** Citations for a sketch: the frozen snapshots only. */
    @Transactional(readOnly = true)
    public List<SketchNoteRef> sourcesOf(String sketchId) {
        return refs.findBySketchIdOrderByCreatedAtAsc(sketchId);
    }

    // ---------------------------------------------------------------- internals

    private NoteNotebook requireNotebook(String userId, String notebookId) {
        return notebooks.findByIdAndUserId(notebookId, userId)
                .orElseThrow(() -> NoteException.notFound("notebook_not_found", "That notebook does not exist."));
    }

    private List<NoteNotebook> requireNotebooks(String userId, List<String> ids) {
        List<NoteNotebook> out = new ArrayList<>();
        if (ids == null) return out;
        for (String id : new LinkedHashSet<>(ids)) {
            if (id != null && !id.isBlank()) out.add(requireNotebook(userId, id.strip()));
        }
        return out;
    }

    private void addToNotebooks(String userId, Note note, List<String> notebookIds) {
        for (NoteNotebook nb : requireNotebooks(userId, notebookIds)) link(nb, note);
    }

    private void link(NoteNotebook nb, Note note) {
        NotebookNoteId id = new NotebookNoteId(nb.getId(), note.getId());
        if (!memberships.existsById(id)) {
            memberships.save(new NotebookNote(nb.getId(), note.getId(), (int) memberships.countByIdNotebookId(nb.getId())));
        }
    }

    private void requireOwnImage(String userId, String fileId) {
        FileAsset f;
        try {
            f = files.requireOwned(fileId, userId);
        } catch (RuntimeException e) {
            throw NoteException.notFound("file_not_found", "That image does not exist.");
        }
        if (f.getContentType() == null || !f.getContentType().toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw NoteException.invalid("invalid", "That file is not an image.");
        }
    }

    private static NoteKind parseKind(String raw) {
        if (raw == null || raw.isBlank()) return NoteKind.TEXT;
        try {
            return NoteKind.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw NoteException.invalid("invalid", "Unknown note kind: " + raw);
        }
    }

    private static String deriveTitle(String body, String url) {
        if (body != null) {
            for (String line : body.split("\n")) {
                String t = NoteText.cleanClip(line, 80);
                if (t != null && !t.isEmpty()) return t;
            }
        }
        String domain = NoteText.domainOf(url);
        return domain != null ? domain : "Untitled note";
    }

    private static String cleanColor(String c) {
        return c != null && c.matches("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$") ? c : null;
    }

    /** Keeps only the known keys, with short values, as JSON text. Anything else a client sends is dropped. */
    private String cleanMeta(Map<String, Object> raw) {
        ObjectNode out = mapper.createObjectNode();
        if (raw != null) {
            for (String key : META_KEYS) {
                Object v = raw.get(key);
                if (v == null) continue;
                JsonNode node = clean(mapper.valueToTree(v), 0);
                if (node != null) out.set(key, node);
            }
        }
        String json = out.toString();
        if (json.length() > MAX_META_CHARS) throw new NoteException(HttpStatus.PAYLOAD_TOO_LARGE, "too_large", "The source details are too large.");
        return json;
    }

    private JsonNode clean(JsonNode v, int depth) {
        if (v.isTextual()) return mapper.getNodeFactory().textNode(NoteText.cleanClip(v.asText(), 500));
        if (v.isNumber() || v.isBoolean()) return v;
        if (depth >= 2) return null;
        if (v.isArray()) {
            ArrayNode a = mapper.createArrayNode();
            for (JsonNode item : v) {
                JsonNode c = clean(item, depth + 1);
                if (c != null) a.add(c);
                if (a.size() >= 30) break;
            }
            return a;
        }
        if (v.isObject()) {
            ObjectNode o = mapper.createObjectNode();
            v.fields().forEachRemaining(e -> {
                if (e.getKey().length() <= 40) {
                    JsonNode c = clean(e.getValue(), depth + 1);
                    if (c != null) o.set(e.getKey(), c);
                }
            });
            return o;
        }
        return null;
    }

    private String citationJson(Note n) {
        ObjectNode c = mapper.createObjectNode();
        c.put("title", n.getTitle());
        c.put("kind", n.getKind().name());
        if (n.getSourceUrl() != null) c.put("url", n.getSourceUrl());
        if (n.getSourceDomain() != null) c.put("domain", n.getSourceDomain());
        c.put("verbatim", n.isVerbatim());
        try {
            JsonNode meta = mapper.readTree(n.getSourceMeta() == null ? "{}" : n.getSourceMeta());
            for (String k : List.of("pageTitle", "doi", "pmid", "authors", "journal", "year", "published", "site", "siteName", "byline", "aiProduct", "model")) {
                if (meta.has(k)) c.set(k, meta.get(k));
            }
        } catch (JsonProcessingException e) {
            // A malformed meta column adds nothing to the citation.
        }
        return c.toString();
    }
}
