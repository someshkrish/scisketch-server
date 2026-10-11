package com.scisketch.render.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns one slide of an illustration document into what the renderer takes: a throwaway copy of the document
 * holding only that slide, with the user's uploaded images resolved. Shared by everything that draws a slide
 * from a document in hand (the live sketch, a saved revision), so they cannot drift apart.
 */
@Service
public class SlideRenderPrep {

    /** The one-slide document plus the slide's identity; {@code layer} is the slide as stored. */
    public record Prepared(Map<String, Object> document, String slideId, String title, int index, JsonNode layer) {
    }

    private final ObjectMapper mapper;
    private final SceneGraphImageInliner inliner;

    public SlideRenderPrep(ObjectMapper mapper, SceneGraphImageInliner inliner) {
        this.mapper = mapper;
        this.inliner = inliner;
    }

    /**
     * @param slideId    the slide to draw, or null
     * @param slideIndex the slide's 0-based position, used when {@code slideId} is null; both null means the first slide
     * @return the prepared slide, or null if the document has no such slide
     */
    @SuppressWarnings("unchecked")
    public Prepared prepare(JsonNode doc, String userId, String slideId, Integer slideIndex) {
        JsonNode layers = doc.path("layers");
        if (!layers.isArray() || layers.isEmpty()) return null;

        int found = -1;
        for (int i = 0; i < layers.size(); i++) {
            boolean match = slideId != null ? slideId.equals(layers.get(i).path("id").asText())
                    : slideIndex == null ? i == 0 : i == slideIndex;
            if (match) {
                found = i;
                break;
            }
        }
        if (found < 0) return null;

        JsonNode layer = layers.get(found);
        String id = layer.path("id").asText();
        Map<String, Object> oneSlide = mapper.convertValue(doc, new TypeReference<LinkedHashMap<String, Object>>() { });
        oneSlide.put("layers", new ArrayList<>(List.of(mapper.convertValue(layer, Map.class))));
        inliner.inline(oneSlide, userId);   // fresh throwaway copy; resolves the user's own uploaded images for the renderer
        return new Prepared(oneSlide, id, layer.path("title").asText(id), found, layer);
    }
}
