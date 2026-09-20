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
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * OneDrive / SharePoint personal + work drives through Microsoft Graph (fixed graph.microsoft.com).
 * Files up to ~4 MB use a single PUT; larger ones use a resumable upload session. A .pptx keeps its
 * native format and its webUrl opens in PowerPoint on the web, so there is no conversion step.
 */
@Component
public class OneDriveProvider implements CloudStorageProvider {
    static final String GRAPH = "https://graph.microsoft.com/v1.0";
    static final int SMALL_UPLOAD_LIMIT = 4_000_000;
    /** Graph requires upload-session chunks to be multiples of 320 KiB. */
    static final int CHUNK_SIZE = 12 * 320 * 1024;
    static final int MAX_LIST_PAGES = 10;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestTemplate restTemplate;

    public OneDriveProvider() {
        this(new RestTemplate());
    }

    OneDriveProvider(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    @Override
    public CloudProvider provider() {
        return CloudProvider.ONEDRIVE;
    }

    @Override
    public CloudFile create(String accessToken, String folderId, String name, String contentType,
                            byte[] data, boolean convertToNative) {
        String target = GRAPH + "/me/drive/items/" + folderId + ":/"
                + UriUtils.encodePathSegment(name, StandardCharsets.UTF_8) + ":";
        try {
            if (data.length <= SMALL_UPLOAD_LIMIT) {
                return put(accessToken, URI.create(target + "/content?@microsoft.graph.conflictBehavior=rename"),
                        contentType, data);
            }
            return uploadInChunks(accessToken, URI.create(target + "/createUploadSession"), "rename", data);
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
        String item = GRAPH + "/me/drive/items/" + fileId;
        try {
            if (data.length <= SMALL_UPLOAD_LIMIT) {
                return put(accessToken, URI.create(item + "/content"), contentType, data);
            }
            return uploadInChunks(accessToken, URI.create(item + "/createUploadSession"), "replace", data);
        } catch (HttpClientErrorException e) {
            int status = e.getStatusCode().value();
            if (status == 404) {
                throw new CloudFileNotFoundException();
            }
            if (status == 400 || status == 403 || status == 409 || status == 423) {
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
            restTemplate.exchange(URI.create(GRAPH + "/me/drive/items/" + fileId), HttpMethod.DELETE,
                    new HttpEntity<>(bearer(accessToken)), Void.class);
        } catch (RuntimeException ignored) {
            // The old file is only a leftover; never fail a delivery over it.
        }
    }

    @Override
    public CloudFolderListing listFolders(String accessToken, String parentId) {
        String base = parentId == null ? GRAPH + "/me/drive/root" : GRAPH + "/me/drive/items/" + parentId;
        try {
            Map<?, ?> current = get(accessToken, URI.create(base + "?$select=id,name"));
            // Graph returns files and folders mixed, 200 per page: follow the next-page links so folders
            // beyond the first page are found, up to a cap so a huge folder can't loop forever.
            List<CloudFolder> folders = new ArrayList<>();
            URI next = URI.create(base + "/children?$select=id,name,folder&$top=200");
            for (int page = 0; next != null && page < MAX_LIST_PAGES; page++) {
                Map<?, ?> children = get(accessToken, next);
                Object value = children == null ? null : children.get("value");
                if (value instanceof List<?> items) {
                    for (Object o : items) {
                        if (o instanceof Map<?, ?> m && m.get("folder") != null && m.get("id") instanceof String id) {
                            folders.add(new CloudFolder(id, String.valueOf(m.get("name"))));
                        }
                    }
                }
                // The bearer token is only ever sent to Graph itself, never to a link pointing elsewhere.
                Object link = children == null ? null : children.get("@odata.nextLink");
                next = link instanceof String l && l.startsWith(GRAPH + "/") ? URI.create(l) : null;
            }
            folders.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
            return new CloudFolderListing(
                    new CloudFolder((String) current.get("id"), String.valueOf(current.get("name"))), folders);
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
    public CloudFolder createFolder(String accessToken, String parentId, String name) {
        String base = parentId == null ? GRAPH + "/me/drive/root" : GRAPH + "/me/drive/items/" + parentId;
        HttpHeaders headers = bearer(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = toJson(Map.of("name", name, "folder", Map.of(), "@microsoft.graph.conflictBehavior", "rename"));
        try {
            Map<?, ?> resp = restTemplate.exchange(URI.create(base + "/children"), HttpMethod.POST,
                    new HttpEntity<>(body, headers), Map.class).getBody();
            if (resp == null || resp.get("id") == null) {
                throw new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "OneDrive returned no folder id");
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

    private CloudFile put(String accessToken, URI uri, String contentType, byte[] data) {
        HttpHeaders headers = bearer(accessToken);
        headers.setContentType(MediaType.parseMediaType(contentType));
        Map<?, ?> resp = restTemplate.exchange(uri, HttpMethod.PUT, new HttpEntity<>(data, headers), Map.class).getBody();
        return toFile(resp);
    }

    private Map<?, ?> get(String accessToken, URI uri) {
        return restTemplate.exchange(uri, HttpMethod.GET, new HttpEntity<>(bearer(accessToken)), Map.class).getBody();
    }

    private CloudFile uploadInChunks(String accessToken, URI createSessionUri, String conflictBehavior, byte[] data) {
        HttpHeaders headers = bearer(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = toJson(Map.of("item", Map.of("@microsoft.graph.conflictBehavior", conflictBehavior)));
        Map<?, ?> session = restTemplate.exchange(createSessionUri, HttpMethod.POST,
                new HttpEntity<>(body, headers), Map.class).getBody();
        if (session == null || !(session.get("uploadUrl") instanceof String uploadUrl)) {
            throw new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "OneDrive did not start an upload");
        }

        if (!uploadUrl.startsWith("https://")) {
            throw new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "OneDrive returned an unsafe upload URL");
        }
        // The upload URL is pre-authenticated: it must NOT carry the bearer token.
        int total = data.length;
        for (int start = 0; start < total; start += CHUNK_SIZE) {
            int end = Math.min(start + CHUNK_SIZE, total) - 1;
            HttpHeaders chunkHeaders = new HttpHeaders();
            chunkHeaders.setContentType(MediaType.APPLICATION_OCTET_STREAM);
            chunkHeaders.set("Content-Range", "bytes " + start + "-" + end + "/" + total);
            byte[] chunk = Arrays.copyOfRange(data, start, end + 1);
            Map<?, ?> resp = restTemplate.exchange(URI.create(uploadUrl), HttpMethod.PUT,
                    new HttpEntity<>(chunk, chunkHeaders), Map.class).getBody();
            if (end + 1 == total) {
                return toFile(resp);
            }
        }
        throw new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "OneDrive upload did not complete");
    }

    private static HttpHeaders bearer(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        return headers;
    }

    private static CloudFile toFile(Map<?, ?> resp) {
        if (resp == null || resp.get("id") == null) {
            throw new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "OneDrive returned no file id");
        }
        return new CloudFile((String) resp.get("id"), (String) resp.get("name"), (String) resp.get("webUrl"));
    }

    private static CloudRequestException mapError(HttpStatusCodeException e) {
        if (e.getStatusCode().value() == 401) {
            return new CloudRequestException(409, "CLOUD_AUTH_EXPIRED", "OneDrive access expired");
        }
        return new CloudRequestException(502, "CLOUD_DELIVERY_FAILED", "OneDrive rejected the request");
    }

    private static String toJson(Map<String, Object> map) {
        try {
            return MAPPER.writeValueAsString(map);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
