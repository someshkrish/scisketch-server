package com.scisketch.render.service;

import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import java.util.Map;
import java.util.logging.Logger;

@Service
public class PdbMetadataService {
    private static final Logger LOGGER = Logger.getLogger(PdbMetadataService.class.getName());
    private final RestTemplate restTemplate;

    public PdbMetadataService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public String fetchTitle(String pdbId) {
        if (pdbId == null || pdbId.length() < 4)
            return null;
        try {
            String url = "https://data.rcsb.org/rest/v1/core/entry/" + pdbId.toLowerCase();
            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response != null && response.containsKey("struct")) {
                Map<String, Object> struct = (Map<String, Object>) response.get("struct");
                return (String) struct.get("title");
            }
        } catch (Exception e) {
            LOGGER.warning("Could not fetch PDB metadata for " + pdbId + ": " + e.getMessage());
        }
        return null;
    }
}
