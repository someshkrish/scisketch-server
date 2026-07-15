package com.scisketch.render.service;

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

    @Value("${scisketch.utils.url:http://localhost:5001}")
    private String utilsUrl;

    @Value("${scisketch.utils.token:secret_token}")
    private String utilsToken;

    public ImageProcessingService(RestTemplate restTemplate, ProteinRecentRepository repository) {
        this.restTemplate = restTemplate;
        this.repository = repository;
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
            p.setThumbnailKey((String) response.get("thumb_md_key"));
            p.setIconKey((String) response.get("thumb_sm_key"));
            p.setStatus(ProcessingStatus.COMPLETED);
            return repository.save(p);
        }).orElse(null);
    }

    private ProteinRecent markAsFailed(String id) {
        return repository.findById(id).map(p -> {
            p.setStatus(ProcessingStatus.FAILED);
            return repository.save(p);
        }).orElse(null);
    }
}
