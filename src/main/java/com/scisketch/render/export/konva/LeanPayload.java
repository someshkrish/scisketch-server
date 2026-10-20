package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.Map;

/**
 * What Spring sends the platform as "sceneGraph" for anything it draws: the translated slides (see {@link KonvaTranslator}) instead of the
 * raw saved document. Every path that renders a slide, poster, export or thumbnail goes through here.
 */
public final class LeanPayload {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private LeanPayload() {
    }

    /**
     * @param sceneGraph   the saved document (or one prepared slide of it), with uploaded pictures already inlined as data URLs
     * @param onlySlideIds the slides wanted, or null/empty for all
     * @throws KonvaTranslator.UnsupportedForExportException for content the translator cannot reproduce (there is no fallback renderer)
     */
    public static JsonNode of(Map<String, Object> sceneGraph, Collection<String> onlySlideIds) {
        JsonNode document = MAPPER.valueToTree(sceneGraph);
        return new KonvaTranslator().translate(document, onlySlideIds);
    }
}
