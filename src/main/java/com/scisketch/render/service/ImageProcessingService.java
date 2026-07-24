package com.scisketch.render.service;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.ProcessingStatus;
import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.repository.ProteinRecentRepository;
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

    @Value("${scisketch.utils.url:http://localhost:5001}")
    private String utilsUrl;

    @Value("${scisketch.utils.token:secret_token}")
    private String utilsToken;

    @Value("${s3.bucket:protein-assets}")
    private String bucket;

    public ImageProcessingService(RestTemplate restTemplate, ProteinRecentRepository repository,
            FileService fileService) {
        this.restTemplate = restTemplate;
        this.repository = repository;
        this.fileService = fileService;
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
            headers.set("x-internal-token", utilsToken);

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
        return repository.findById(id).map(p -> {
            String thumbMdKey = (String) response.get("thumb_md_key");
            String thumbSmKey = (String) response.get("thumb_sm_key");
            long originalSize = sizeOf(response.get("original_size"));
            long thumbMdSize = sizeOf(response.get("thumb_md_size"));
            long thumbSmSize = sizeOf(response.get("thumb_sm_size"));

            // process_image() crops the original in place at the same key — refresh its
            // bookkeeping rather than registering a new FileAsset for the same object.
            if (originalSize > 0 && p.getOriginalImageFile() != null) {
                fileService.updateMetadata(p.getOriginalImageFile().getId(), originalSize, "image/png");
            }
            if (thumbMdKey != null) {
                p.setThumbnailFile(fileService.registerExisting(bucket, thumbMdKey, thumbMdSize, "image/png",
                        p.getUser(), FileCategory.PROTEIN));
            }
            if (thumbSmKey != null) {
                p.setIconFile(fileService.registerExisting(bucket, thumbSmKey, thumbSmSize, "image/png",
                        p.getUser(), FileCategory.PROTEIN));
            }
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
