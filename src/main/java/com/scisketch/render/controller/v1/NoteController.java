package com.scisketch.render.controller.v1;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.Note;
import com.scisketch.render.modal.NoteNotebook;
import com.scisketch.render.modal.NoteSource;
import com.scisketch.render.security.apitoken.ApiTokenAuthentication;
import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.NoteException;
import com.scisketch.render.service.NoteService;
import com.scisketch.render.service.NoteViews;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Notes REST API (web app, browser extension). Everything is scoped to the caller and private to them.
 *
 * <p>Token scopes: the browser extension holds {@code notes:capture} only, which can add a note and list notebook
 * NAMES but never read, change or delete a note. Reading needs {@code notes:read}, changing {@code notes:write},
 * deleting {@code notes:delete} (never in a preset). Agents normally use the MCP tools instead; they call the same
 * {@link NoteService}.</p>
 */
@RestController
@RequestMapping("/notes/v1")
public class NoteController {
    private final NoteService notes;
    private final CurrentOrgResolver currentOrg;
    private final ObjectMapper mapper;

    public NoteController(NoteService notes, CurrentOrgResolver currentOrg, ObjectMapper mapper) {
        this.notes = notes;
        this.currentOrg = currentOrg;
        this.mapper = mapper;
    }

    public record CaptureBody(String kind, String title, String bodyMd, String sourceUrl, Map<String, Object> sourceMeta,
            String whySaved, List<String> tags, List<String> notebookIds, String capturedVia, Boolean verbatim,
            String clientCaptureId, String fileId) {
    }

    public record NotebookBody(String name, String description, String color) {
    }

    public record NoteBody(String title, String bodyMd, String whySaved, String summary, List<String> tags, Boolean pinned) {
    }

    // ---- capture (the extension) -----------------------------------------------------------------

    /** Idempotent: the same {@code clientCaptureId} or the same content returns the note that already exists (200). */
    @PostMapping("/capture")
    @TokenScope("notes:capture")
    public ResponseEntity<?> capture(@AuthenticationPrincipal String userId, @RequestBody CaptureBody b) {
        NoteService.CaptureResult r = notes.capture(userId, currentOrg.resolve(userId), new NoteService.CaptureInput(
                b.kind(), b.title(), b.bodyMd(), b.sourceUrl(), b.sourceMeta(), b.whySaved(), b.tags(), b.notebookIds(),
                capturedVia(b.capturedVia()), b.verbatim(), b.clientCaptureId(), b.fileId()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", r.created() ? "created" : "existing");
        // Only a summary comes back: a capture-only token must never be able to read a note's text.
        out.put("note", NoteViews.brief(r.note(), notes.notebookIdsFor(List.of(r.note().getId())).get(r.note().getId()), mapper));
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(out);
    }

    /**
     * Saves a picture (a screenshot pasted from the clipboard, or a chosen file) as a note. Multipart: the picture in
     * {@code file}, everything else as optional text fields ({@code notebookIds} and {@code tags} are comma separated).
     * The server decides what the bytes are (PNG, JPEG, GIF, WebP only) and stores them as one of the user's uploads.
     */
    @PostMapping(value = "/capture/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @TokenScope("notes:capture")
    public ResponseEntity<?> captureImage(@AuthenticationPrincipal String userId, @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String title, @RequestParam(required = false) String whySaved,
            @RequestParam(required = false) String tags, @RequestParam(required = false) String notebookIds,
            @RequestParam(required = false) String sourceUrl, @RequestParam(required = false) String pageTitle,
            @RequestParam(required = false) String clientCaptureId, @RequestParam(required = false) String capturedVia) throws IOException {
        // pageTitle: the title of the web page the picture came from, kept for the citation.
        Map<String, Object> meta = pageTitle == null || pageTitle.isBlank() ? null : Map.of("pageTitle", pageTitle);
        NoteService.CaptureResult r = notes.captureImage(userId, currentOrg.resolve(userId), file.getBytes(), new NoteService.CaptureInput(
                "IMAGE", title, null, sourceUrl, meta, whySaved, split(tags), split(notebookIds), capturedVia(capturedVia), true, clientCaptureId, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", r.created() ? "created" : "existing");
        out.put("note", NoteViews.brief(r.note(), notes.notebookIdsFor(List.of(r.note().getId())).get(r.note().getId()), mapper));
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(out);
    }

    /**
     * Saves a PDF as a note (web app only: deliberately NOT {@code @TokenScope}d, so API tokens and the browser extension cannot reach it). Multipart:
     * the PDF in {@code file}, the rest optional text fields. Its text is extracted on the platform so assistants can read and cite it.
     */
    @PostMapping(value = "/capture/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> capturePdf(@AuthenticationPrincipal String userId, @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String title, @RequestParam(required = false) String whySaved,
            @RequestParam(required = false) String tags, @RequestParam(required = false) String notebookIds,
            @RequestParam(required = false) String sourceUrl, @RequestParam(required = false) String clientCaptureId) throws IOException {
        NoteService.CaptureResult r = notes.capturePdf(userId, currentOrg.resolve(userId), file.getBytes(), file.getOriginalFilename(), new NoteService.CaptureInput(
                "FILE", title, null, sourceUrl, null, whySaved, split(tags), split(notebookIds), NoteSource.WEB_APP, true, clientCaptureId, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", r.created() ? "created" : "existing");
        out.put("note", NoteViews.brief(r.note(), notes.notebookIdsFor(List.of(r.note().getId())).get(r.note().getId()), mapper));
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK).body(out);
    }

    private static List<String> split(String commaSeparated) {
        if (commaSeparated == null || commaSeparated.isBlank()) return List.of();
        return Arrays.stream(commaSeparated.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** Notebook names for the extension's "save to" picker. No counts, no note content. */
    @GetMapping("/capture-targets")
    @TokenScope("notes:capture")
    public ResponseEntity<?> captureTargets(@AuthenticationPrincipal String userId) {
        List<Map<String, Object>> list = notes.listNotebooks(userId).notebooks().stream()
                .map(nb -> Map.<String, Object>of("id", nb.getId(), "name", nb.getName())).toList();
        return ResponseEntity.ok(Map.of("notebooks", list));
    }

    // ---- notebooks -------------------------------------------------------------------------------

    @GetMapping("/notebooks")
    @TokenScope("notes:read")
    public ResponseEntity<?> notebooks(@AuthenticationPrincipal String userId) {
        NoteService.NotebookList l = notes.listNotebooks(userId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("notebooks", l.notebooks().stream().map(nb -> NoteViews.notebook(nb, l.counts().getOrDefault(nb.getId(), 0L))).toList());
        out.put("inboxCount", l.inboxCount());
        out.put("totalCount", l.totalCount());
        return ResponseEntity.ok(out);
    }

    @PostMapping("/notebooks")
    @TokenScope("notes:write")
    public ResponseEntity<?> createNotebook(@AuthenticationPrincipal String userId, @RequestBody NotebookBody b) {
        NoteNotebook nb = notes.createNotebook(userId, currentOrg.resolve(userId), b.name(), b.description(), b.color());
        return ResponseEntity.status(HttpStatus.CREATED).body(NoteViews.notebook(nb, 0));
    }

    @PatchMapping("/notebooks/{id}")
    @TokenScope("notes:write")
    public ResponseEntity<?> updateNotebook(@AuthenticationPrincipal String userId, @PathVariable String id, @RequestBody NotebookBody b) {
        NoteNotebook nb = notes.updateNotebook(userId, id, b.name(), b.description(), b.color());
        return ResponseEntity.ok(NoteViews.notebook(nb, notes.listNotebooks(userId).counts().getOrDefault(nb.getId(), 0L)));
    }

    /** Removes the notebook only; its notes stay (back in the Inbox unless they are in another notebook). */
    @DeleteMapping("/notebooks/{id}")
    @TokenScope("notes:delete")
    public ResponseEntity<?> deleteNotebook(@AuthenticationPrincipal String userId, @PathVariable String id) {
        notes.deleteNotebook(userId, id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/notebooks/{notebookId}/notes/{noteId}")
    @TokenScope("notes:write")
    public ResponseEntity<?> addToNotebook(@AuthenticationPrincipal String userId, @PathVariable String notebookId, @PathVariable String noteId) {
        notes.addToNotebook(userId, notebookId, noteId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/notebooks/{notebookId}/notes/{noteId}")
    @TokenScope("notes:write")
    public ResponseEntity<?> removeFromNotebook(@AuthenticationPrincipal String userId, @PathVariable String notebookId, @PathVariable String noteId) {
        notes.removeFromNotebook(userId, notebookId, noteId);
        return ResponseEntity.noContent().build();
    }

    // ---- notes -----------------------------------------------------------------------------------

    @GetMapping("/notes")
    @TokenScope("notes:read")
    public ResponseEntity<?> list(@AuthenticationPrincipal String userId,
            @RequestParam(required = false) String notebookId, @RequestParam(defaultValue = "false") boolean inbox,
            @RequestParam(required = false) String kind, @RequestParam(required = false) String tag,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "24") int size) {
        NoteService.Page p = notes.list(userId, new NoteService.ListFilter(notebookId, inbox, kind, tag, q), page, size);
        Map<String, List<String>> nbs = notes.notebookIdsFor(p.items().stream().map(Note::getId).toList());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("notes", p.items().stream().map(n -> NoteViews.brief(n, nbs.get(n.getId()), mapper)).toList());
        out.put("total", p.total());
        out.put("page", Math.max(0, page));
        out.put("size", Math.max(1, Math.min(size, 100)));
        return ResponseEntity.ok(out);
    }

    @GetMapping("/notes/{id}")
    @TokenScope("notes:read")
    public ResponseEntity<?> get(@AuthenticationPrincipal String userId, @PathVariable String id) {
        Note n = notes.get(userId, id);
        return ResponseEntity.ok(NoteViews.full(n, notes.notebookIdsFor(List.of(id)).get(id), mapper));
    }

    @PatchMapping("/notes/{id}")
    @TokenScope("notes:write")
    public ResponseEntity<?> update(@AuthenticationPrincipal String userId, @PathVariable String id, @RequestBody NoteBody b) {
        Note n = notes.update(userId, id, new NoteService.NotePatch(b.title(), b.bodyMd(), b.whySaved(), b.summary(), b.tags(), b.pinned()));
        return ResponseEntity.ok(NoteViews.full(n, notes.notebookIdsFor(List.of(id)).get(id), mapper));
    }

    @DeleteMapping("/notes/{id}")
    @TokenScope("notes:delete")
    public ResponseEntity<?> delete(@AuthenticationPrincipal String userId, @PathVariable String id) {
        notes.delete(userId, id);
        return ResponseEntity.noContent().build();
    }

    // ---- errors ----------------------------------------------------------------------------------

    @ExceptionHandler(NoteException.class)
    public ResponseEntity<Map<String, String>> onNoteError(NoteException e) {
        return ResponseEntity.status(e.status()).body(Map.of("error", e.code(), "message", e.getMessage()));
    }

    /** A client may only claim to be the extension or the web app; MCP is set by the MCP tools, never by a caller. */
    private static NoteSource capturedVia(String claimed) {
        boolean token = SecurityContextHolder.getContext().getAuthentication() instanceof ApiTokenAuthentication;
        if ("EXT_AI_BUTTON".equals(claimed) && token) return NoteSource.EXT_AI_BUTTON;
        if ("EXTENSION".equals(claimed) && token) return NoteSource.EXTENSION;
        if ("WEB_APP".equals(claimed) && !token) return NoteSource.WEB_APP;
        return token ? NoteSource.EXTENSION : NoteSource.WEB_APP;
    }
}
