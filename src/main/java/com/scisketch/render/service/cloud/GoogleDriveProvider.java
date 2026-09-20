package com.scisketch.render.service.cloud;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.service.CloudRequestException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Google Drive v3 over fixed googleapis.com URLs. The JDK-backed RestTemplate can't send
 * PATCH, so in-place updates are POSTs carrying Google's supported X-HTTP-Method-Override.
 */
@Component
public class GoogleDriveProvider implements CloudStorageProvider {
    static final String UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files";
    static final String FILES_URL = "https://www.googleapis.com/drive/v3/files";
    static final String SLIDES_MIME = "application/vnd.google-apps.presentation";
    private static final String FIELDS = "id,name,webViewLink";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestTemplate restTemplate;

    public GoogleDriveProvider() {
        this(new RestTemplate());
    }

    GoogleDriveProvider(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    @Override
    public CloudProvider provider() {
        return CloudProvider.GOOGLE_DRIVE;
    }

    @Override
    public CloudFile create(String accessToken, String folderId, String name, String contentType,
                            byte[] data, boolean convertToNative) {
        String boundary = "scisketch-" + UUID.randomUUID();
        Map<String, Object> metadata = convertToNative
                ? Map.of("name", name, "parents", List.of(folderId), "mimeType", SLIDES_MIME)
                : Map.of("name", name, "parents", List.of(folderId));

        HttpHeaders headers = bearer(accessToken);
        headers.setContentType(MediaType.parseMediaType("multipart/related; boundary=" + boundary));
        byte[] body = multipartBody(boundary, toJson(metadata), contentType, data);
        try {
            Map<?, ?> resp = restTemplate.exchange(UPLOAD_URL + "?uploadType=multipart&fields=" + FIELDS,
                    HttpMethod.POST, new HttpEntity<>(body, headers), Map.class).getBody();
            return toFile(resp);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 404) {
                throw new CloudFolderNotFoundException();
            }
            throw mapError(e);
        } catch (HttpStatusCodeException e) {
            throw mapError(e);
        }
    }

    @Override
    public CloudFile overwrite(String accessToken, String fileId, String contentType, byte[] data) {
        HttpHeaders headers = bearer(accessToken);
        headers.setContentType(MediaType.parseMediaType(contentType));
        headers.set("X-HTTP-Method-Override", "PATCH");
        try {
            Map<?, ?> resp = restTemplate.exchange(
                    UPLOAD_URL + "/" + fileId + "?uploadType=media&fields=" + FIELDS,
                    HttpMethod.POST, new HttpEntity<>(data, headers), Map.class).getBody();
            return toFile(resp);
        } catch (HttpClientErrorException e) {
            int status = e.getStatusCode().value();
            if (status == 404) {
                throw new CloudFileNotFoundException();
            }
            if (status == 400 || status == 403 || status == 415) {
                throw new CloudOverwriteRejectedException();
            }
            throw mapError(e);
        } catch (HttpStatusCodeException e) {
            throw mapError(e);
        }
    }

    @Override
    public void trashQuietly(String accessToken, String fileId) {
        try {
            HttpHeaders headers = bearer(accessToken);
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-HTTP-Method-Override", "PATCH");
            restTemplate.exchange(FILES_URL + "/" + fileId + "?fields=id", HttpMethod.POST,
                    new HttpEntity<>(toJson(Map.of("trashed", true)), headers), Map.class);
        } catch (RuntimeException ignored) {
            // The old file is only a leftover; never fail a delivery over it.
        }
    }

    @Override
    public CloudFolder createFolder(String accessToken, String parentId, String name) {
        Map<String, Object> metadata = parentId == null
                ? Map.of("name", name, "mimeType", "application/vnd.google-apps.folder")
                : Map.of("name", name, "mimeType", "application/vnd.google-apps.folder", "parents", List.of(parentId));
        HttpHeaders headers = bearer(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            Map<?, ?> resp = restTemplate.exchange(FILES_URL + "?fields=id,name", HttpMethod.POST,
                    new HttpEntity<>(toJson(metadata), headers), Map.class).getBody();
            if (resp == null || resp.get("id") == null) {
                throw new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "Google Drive returned no folder id");
            }
            return new CloudFolder((String) resp.get("id"), String.valueOf(resp.get("name")));
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 404) {
                throw new CloudFolderNotFoundException();
            }
            throw mapError(e);
        } catch (HttpStatusCodeException e) {
            throw mapError(e);
        }
    }

    private static HttpHeaders bearer(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        return headers;
    }

    private static CloudFile toFile(Map<?, ?> resp) {
        if (resp == null || resp.get("id") == null) {
            throw new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "Google Drive returned no file id");
        }
        return new CloudFile((String) resp.get("id"), (String) resp.get("name"), (String) resp.get("webViewLink"));
    }

    private static CloudRequestException mapError(HttpStatusCodeException e) {
        if (e.getStatusCode().value() == 401) {
            return new CloudRequestException(409, "CLOUD_AUTH_EXPIRED", "Google Drive access expired");
        }
        return new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "Google Drive rejected the upload");
    }

    private static String toJson(Map<String, Object> map) {
        try {
            return MAPPER.writeValueAsString(map);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] multipartBody(String boundary, String metadataJson, String contentType, byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + 512);
        write(out, "--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"
                + metadataJson + "\r\n--" + boundary + "\r\nContent-Type: " + contentType + "\r\n\r\n");
        out.writeBytes(data);
        write(out, "\r\n--" + boundary + "--");
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.UTF_8));
    }
}
