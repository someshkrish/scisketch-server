package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SceneGraphImageInlinerTest {

    private final FileService files = mock(FileService.class);
    private final FileAccessService access = mock(FileAccessService.class);
    private final SceneGraphImageInliner inliner = new SceneGraphImageInliner(files, access);

    private void fileReadableBy(String fileId, String userId, byte[] bytes) {
        FileAsset asset = mock(FileAsset.class);
        when(asset.getContentType()).thenReturn("image/png");
        when(access.requireReadable(fileId, userId)).thenReturn(asset);
        when(files.download(fileId)).thenReturn(new ByteArrayInputStream(bytes));
    }

    private static Map<String, Object> node(String type, String subType, String url) {
        Map<String, Object> m = new java.util.HashMap<>();
        m.put("type", type);
        if (subType != null) m.put("subType", subType);
        m.put("properties", new java.util.HashMap<>(Map.of("url", url)));
        return m;
    }

    @SuppressWarnings("unchecked")
    private static String urlOf(Map<String, Object> node) {
        return (String) ((Map<String, Object>) node.get("properties")).get("url");
    }

    @Test
    void inlinesIllustrationImagesAndPosterImageFrames() {
        fileReadableBy("f1", "u1", new byte[] {1, 2, 3});
        Map<String, Object> illustrationImage = node("image", null, "/api/s3/download/f1");
        Map<String, Object> posterFrame = node("group", "imageContainer", "/api/s3/download/f1");
        inliner.inline(Map.of("nodes", List.of(illustrationImage, posterFrame)), "u1");

        assertThat(urlOf(illustrationImage)).startsWith("data:image/png;base64,");
        assertThat(urlOf(posterFrame)).startsWith("data:image/png;base64,");
    }

    @Test
    void leavesOtherNodesAndUnreadableFilesAlone() {
        Map<String, Object> text = node("text", "text", "/api/s3/download/f2");
        Map<String, Object> unreadable = node("group", "imageContainer", "/api/s3/download/f3");
        when(access.requireReadable("f3", "u1")).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN));
        inliner.inline(List.of(text, unreadable), "u1");

        assertThat(urlOf(text)).isEqualTo("/api/s3/download/f2");
        assertThat(urlOf(unreadable)).as("someone else's file is never inlined").isEqualTo("/api/s3/download/f3");
    }

    @Test
    void inlinesAPostersBackgroundImageButNotSomeoneElsesFile() {
        fileReadableBy("bg1", "u1", new byte[] {9, 9});
        when(access.requireReadable("bg2", "u1")).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN));
        Map<String, Object> mine = new java.util.HashMap<>(Map.of("backgroundImage", "/api/s3/download/bg1"));
        Map<String, Object> theirs = new java.util.HashMap<>(Map.of("backgroundImage", "/api/s3/download/bg2"));
        Map<String, Object> editorDataUrl = new java.util.HashMap<>(Map.of("backgroundImage", "data:image/png;base64,AAAA"));
        inliner.inline(mine, "u1");
        inliner.inline(theirs, "u1");
        inliner.inline(editorDataUrl, "u1");

        assertThat((String) mine.get("backgroundImage")).startsWith("data:image/png;base64,");
        assertThat(theirs.get("backgroundImage")).as("an unreadable file stays a reference").isEqualTo("/api/s3/download/bg2");
        assertThat(editorDataUrl.get("backgroundImage")).as("the editor's own data URL is untouched").isEqualTo("data:image/png;base64,AAAA");
    }
}
