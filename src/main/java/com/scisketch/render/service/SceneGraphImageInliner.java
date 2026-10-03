package com.scisketch.render.service;

import com.scisketch.render.modal.FileAsset;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the stored-file references inside a scene graph into inline {@code data:} URLs, so the
 * unauthenticated headless renderer can draw them (it cannot call {@code /s3/download}, which
 * needs a signed-in user). Used by {@link ExportService} (exports) and by the image-import flow
 * (rendering one slide at a chosen resolution).
 *
 * <p>An uploaded image's node (an illustration {@code image}, or a poster {@code imageContainer} frame) stores a short {@code /s3/download/{fileId}} reference (keeps
 * autosaves small). It matches both the {@code /api/s3/download/{id}} form the client stores and
 * the bare {@code /s3/download/{id}} form, so it does not depend on the client's proxy prefix.</p>
 *
 * <p><b>Runs as a user.</b> Each file is read only if that user may read it
 * ({@link FileAccessService#requireReadable}). Without that check, a scene graph carrying another
 * user's file id could be exported or imported to read the file. An unreadable or deleted file is
 * left as the short reference (the image renders blank) instead of failing the whole job.</p>
 */
@Service
public class SceneGraphImageInliner {

    private static final Logger LOGGER = Logger.getLogger(SceneGraphImageInliner.class.getName());

    private static final Pattern UPLOAD_URL_PATTERN = Pattern.compile("/s3/download/([^/?\"]+)");

    private final FileService fileService;
    private final FileAccessService fileAccessService;

    public SceneGraphImageInliner(FileService fileService, FileAccessService fileAccessService) {
        this.fileService = fileService;
        this.fileAccessService = fileAccessService;
    }

    /**
     * Mutates the given parsed tree in place. The caller owns a fresh, throwaway parse of the scene
     * graph (never the live stored copy), so nothing persisted is touched.
     */
    public void inline(Object sceneGraph, String userId) {
        inline(sceneGraph, new HashMap<>(), userId);
    }

    @SuppressWarnings("unchecked")
    private void inline(Object node, Map<String, String> dataUrlCache, String userId) {
        if (node instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) node;
            // Illustration pictures are type "image"; a poster's image frame is a "group" with subType "imageContainer"
            // that carries the same properties.url, so both need resolving or the poster renders with empty frames.
            if (("image".equals(map.get("type")) || "imageContainer".equals(map.get("subType"))) && map.get("properties") instanceof Map) {
                Map<String, Object> properties = (Map<String, Object>) map.get("properties");
                Object urlObj = properties.get("url");
                if (urlObj instanceof String) {
                    String fileId = extractUploadFileId((String) urlObj);
                    if (fileId != null) {
                        String dataUrl = dataUrlCache.computeIfAbsent(fileId, id -> resolveUploadDataUrl(id, userId));
                        if (dataUrl != null) {
                            properties.put("url", dataUrl);
                        }
                    }
                }
            }
            // a poster's canvas background image sits on the document itself, not on a node
            if (map.get("backgroundImage") instanceof String bg) {
                String fileId = extractUploadFileId(bg);
                if (fileId != null) {
                    String dataUrl = dataUrlCache.computeIfAbsent(fileId, id -> resolveUploadDataUrl(id, userId));
                    if (dataUrl != null) map.put("backgroundImage", dataUrl);
                }
            }
            for (Object value : map.values()) {
                inline(value, dataUrlCache, userId);
            }
        } else if (node instanceof List) {
            for (Object item : (List<?>) node) {
                inline(item, dataUrlCache, userId);
            }
        }
    }

    static String extractUploadFileId(String url) {
        Matcher matcher = UPLOAD_URL_PATTERN.matcher(url);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** One file's bytes as a data: URL, or null if it cannot be resolved or the user may not read it. */
    private String resolveUploadDataUrl(String fileId, String userId) {
        try {
            FileAsset file = fileAccessService.requireReadable(fileId, userId);
            byte[] bytes;
            try (InputStream is = fileService.download(fileId)) {
                bytes = is.readAllBytes();
            }
            String contentType = file.getContentType() != null ? file.getContentType() : "application/octet-stream";
            return "data:" + contentType + ";base64," + Base64.getEncoder().encodeToString(bytes);
        } catch (Exception e) {
            LOGGER.warning("Could not inline uploaded image " + fileId + ": " + e.getMessage());
            return null;
        }
    }
}
