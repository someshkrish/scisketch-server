package com.scisketch.render.service;

import com.scisketch.render.modal.ProcessingStatus;
import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.repository.ProteinRecentRepository;
import org.springframework.beans.factory.annotation.Value;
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

    public ImageProcessingService(RestTemplate restTemplate, ProteinRecentRepository repository) {
        this.restTemplate = restTemplate;
        this.repository = repository;
    }

    @Async
    public void processAsynchronously(String proteinRecentId, String imageKey, String pdbId) {
        try {
            String url = utilsUrl + "/process";

            Map<String, String> request = new HashMap<>();
            request.put("key", imageKey);
            request.put("pdbId", pdbId);

            Map<String, Object> response = restTemplate.postForObject(url, request, Map.class);

            if (response != null && "success".equals(response.get("status"))) {
                updateProteinRecent(proteinRecentId, response);
            } else {
                markAsFailed(proteinRecentId);
            }
        } catch (Exception e) {
            markAsFailed(proteinRecentId);
        }
    }

    private void updateProteinRecent(String id, Map<String, Object> response) {
        repository.findById(id).ifPresent(p -> {
            p.setThumbnailKey((String) response.get("thumb_md_key"));
            p.setIconKey((String) response.get("thumb_sm_key"));
            p.setStatus(ProcessingStatus.COMPLETED);
            repository.save(p);
        });
    }

    private void markAsFailed(String id) {
        repository.findById(id).ifPresent(p -> {
            p.setStatus(ProcessingStatus.FAILED);
            repository.save(p);
        });
    }
}
