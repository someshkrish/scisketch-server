package com.scisketch.render.service;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.ProcessingStatus;
import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.repository.ProteinRecentRepository;
import com.scisketch.render.security.ServiceIdentityTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

@Service
public class ImageProcessingService {

    private final RestTemplate restTemplate;
    private final ProteinRecentRepository repository;
    private final FileService fileService;
    private final ServiceIdentityTokenService tokenService;

    @Value("${scisketch.utils.url:http://localhost:5001}")
    private String utilsUrl;

    @Value("${platform.spring-service.secret}")
    private String springServiceSecret;

    @Value("${s3.bucket:protein-assets}")
    private String bucket;

    public ImageProcessingService(RestTemplate restTemplate, ProteinRecentRepository repository,
            FileService fileService, ServiceIdentityTokenService tokenService) {
        this.restTemplate = restTemplate;
        this.repository = repository;
        this.fileService = fileService;
        this.tokenService = tokenService;
    }

    @Async
    public void processAsynchronously(String proteinId, String imageKey, String pdbId) {
        process(proteinId, imageKey, pdbId);
    }

    public ProteinRecent processSynchronously(String proteinId, String imageKey, String pdbId) {
        return process(proteinId, imageKey, pdbId);
    }

    private ProteinRecent process(String proteinId, String imageKey, String pdbId) {
        try {
            String url = utilsUrl + "/process";
            Map<String, String> request = new HashMap<>();
            request.put("key", imageKey);
            request.put("pdbId", pdbId);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));

            @SuppressWarnings("unchecked")
            Map<String, Object> response = restTemplate.postForObject(
                    url, new HttpEntity<>(request, headers), Map.class);

            if (response != null && "success".equals(response.get("status"))) {
                return updateProteinRecent(proteinId, response);
            } else {
                return markAsFailed(proteinId);
            }
        } catch (Exception e) {
            return markAsFailed(proteinId);
        }
    }

    private ProteinRecent updateProteinRecent(String id, Map<String, Object> response) {
        // Both thumbnails are required together -- process_image() (scisketch-platform) never
        // produces one without the other on a "success" response, so a response reporting
        // success with either key missing/blank is treated as malformed and thrown, which the
        // caller's existing try/catch (see process()) converts into markAsFailed() -- the same
        // strict-required-fields rule used by InternalCallbackController's callback handlers,
        // via the same RemoteFileResult extractor, replacing this method's previous silent
        // per-key skip (`if (thumbMdKey != null) { ... }`, with no error if absent).
        RemoteFileResult thumbMd = RemoteFileResult.require(response, "thumb_md_key", null, "thumb_md_size", "image/png");
        RemoteFileResult thumbSm = RemoteFileResult.require(response, "thumb_sm_key", null, "thumb_sm_size", "image/png");
        long originalSize = sizeOf(response.get("original_size"));

        return repository.findById(id).map(p -> {
            // process_image() crops the original in place at the same key — refresh its
            // bookkeeping rather than registering a new FileAsset for the same object. Not
            // modeled as a RemoteFileResult since there's no new key here, just a size refresh
            // on an already-known FileAsset.
            if (originalSize > 0 && p.getOriginalImageFile() != null) {
                fileService.updateMetadata(p.getOriginalImageFile().getId(), originalSize, "image/png");
            }
            p.setThumbnailFile(fileService.registerExisting(bucket, thumbMd.key(), thumbMd.sizeBytes(),
                    thumbMd.contentType(), p.getUser(), FileCategory.PROTEIN));
            p.setIconFile(fileService.registerExisting(bucket, thumbSm.key(), thumbSm.sizeBytes(),
                    thumbSm.contentType(), p.getUser(), FileCategory.PROTEIN));
            p.setStatus(ProcessingStatus.COMPLETED);
            return repository.save(p);
        }).orElse(null);
    }

    private static long sizeOf(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private ProteinRecent markAsFailed(String id) {
        return repository.findById(id).map(p -> {
            p.setStatus(ProcessingStatus.FAILED);
            return repository.save(p);
        }).orElse(null);
    }
}
