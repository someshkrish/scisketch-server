package com.scisketch.render.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.Note;
import com.scisketch.render.modal.NoteNotebook;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** How notes and notebooks look in JSON, for the REST API and for MCP. Bodies are only included where asked for. */
public final class NoteViews {
    private NoteViews() {
    }

    /** A note without its text: enough to list, digest and show what was captured. */
    public static Map<String, Object> brief(Note n, List<String> notebookIds, ObjectMapper mapper) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.getId());
        m.put("kind", n.getKind().name());
        m.put("title", n.getTitle());
        m.put("excerpt", n.getExcerpt());
        m.put("summary", n.getSummary());
        m.put("whySaved", n.getWhySaved());
        m.put("sourceUrl", n.getSourceUrl());
        m.put("sourceDomain", n.getSourceDomain());
        m.put("sourceMeta", meta(n, mapper));
        m.put("fileId", n.getFileId());
        m.put("capturedVia", n.getCapturedVia().name());
        m.put("verbatim", n.isVerbatim());
        m.put("pinned", n.isPinned());
        m.put("tags", n.getTagList());
        m.put("notebookIds", notebookIds == null ? List.of() : notebookIds);
        m.put("hasBody", n.getBodyMd() != null && !n.getBodyMd().isEmpty());
        m.put("createdAt", n.getCreatedAt());
        m.put("updatedAt", n.getUpdatedAt());
        return m;
    }

    /** A note with its full text (the owner's own view). */
    public static Map<String, Object> full(Note n, List<String> notebookIds, ObjectMapper mapper) {
        Map<String, Object> m = brief(n, notebookIds, mapper);
        m.put("bodyMd", n.getBodyMd());
        return m;
    }

    public static Map<String, Object> notebook(NoteNotebook nb, long noteCount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", nb.getId());
        m.put("name", nb.getName());
        m.put("description", nb.getDescription());
        m.put("color", nb.getColor());
        m.put("noteCount", noteCount);
        m.put("etag", String.valueOf(nb.getVersion()));
        m.put("createdAt", nb.getCreatedAt());
        m.put("updatedAt", nb.getUpdatedAt());
        return m;
    }

    private static Object meta(Note n, ObjectMapper mapper) {
        try {
            JsonNode node = mapper.readTree(n.getSourceMeta() == null ? "{}" : n.getSourceMeta());
            return mapper.convertValue(node, Object.class);
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }
}
