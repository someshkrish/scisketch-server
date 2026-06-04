package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ExportJobRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

@Service
public class ExportService {
    private static final Logger LOGGER = Logger.getLogger(ExportService.class.getName());

    private final ExportJobRepository exportJobRepository;
    private final S3Service s3Service;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Value("${s3.bucket:protein-assets}")
    private String bucket;

    @Value("${export.microservice.url:http://scisketch-node-microservice:4000}")
    private String nodeMicroserviceUrl;

    @Value("${export.microservice.token:secret_token}")
    private String nodeMicroserviceToken;

    @Value("${spring.application.url:http://scisketch-server:8080}")
    private String serverUrl;

    @Value("${SCISKETCH_UTILS_URL:http://scisketch-utils:5001}")
    private String pythonUtilsUrl;

    @Value("${export.callback.token}")
    private String callbackToken;

    @Value("${s3.bucket.download:sketch-download}")
    private String downloadBucket;

    public ExportService(ExportJobRepository exportJobRepository,
                         S3Service s3Service,
                         RestTemplate restTemplate) {
        this.exportJobRepository = exportJobRepository;
        this.s3Service = s3Service;
        this.restTemplate = restTemplate;
        this.objectMapper = new ObjectMapper();
    }

    public ExportJob createExportJob(Sketch sketch, Users user, String format, List<String> slideIds, Map<String, Object> exportOptions) {
        ExportJob job = new ExportJob();
        job.setSketch(sketch);
        job.setUser(user);
        job.setFormat(format);
        job.setStatus("PENDING");
        job = exportJobRepository.save(job);

        boolean isSlideExport = !"csv".equalsIgnoreCase(format) && !"png".equalsIgnoreCase(format) && !"jpeg".equalsIgnoreCase(format);

        try {
            if (isSlideExport) {
                // 1. Fetch Scene Graph from S3
                String sceneGraphJson = "{}";
                if (sketch.getS3Key() != null && !sketch.getS3Key().isBlank()) {
                    try (InputStream is = s3Service.downloadFile(bucket, sketch.getS3Key())) {
                        sceneGraphJson = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
                Map<String, Object> sceneGraph = objectMapper.readValue(sceneGraphJson, Map.class);

                // 2. Prepare Payload
                Map<String, Object> payload = new HashMap<>();
                payload.put("jobId", job.getId());
                payload.put("sketchId", sketch.getId());
                payload.put("sceneGraph", sceneGraph);
                payload.put("format", format);
                payload.put("slideIds", slideIds);
                
                // Extract and persist export options
                int dpi = exportOptions != null && exportOptions.get("dpi") instanceof Number
                        ? ((Number) exportOptions.get("dpi")).intValue() : 150;
                String colorSpace = exportOptions != null ? (String) exportOptions.getOrDefault("colorSpace", "RGB (Screen)") : "RGB (Screen)";
                String imgFormat = exportOptions != null ? (String) exportOptions.getOrDefault("imgFormat", "PNG") : "PNG";

                Double pdfQuality = null;
                if (exportOptions != null && exportOptions.containsKey("pdfQuality")) {
                    pdfQuality = ((Number) exportOptions.get("pdfQuality")).doubleValue();
                    job.setPdfQuality(pdfQuality);
                }

                job.setDpi(dpi);
                job.setColorSpace(colorSpace);
                job.setImgFormat(imgFormat);
                job = exportJobRepository.save(job);

                Map<String, Object> options = new HashMap<>();
                options.put("dpi", dpi);
                options.put("colorSpace", colorSpace);
                options.put("imgFormat", imgFormat);
                if (pdfQuality != null) {
                    options.put("pdfQuality", pdfQuality);
                }
                payload.put("options", options);

                payload.put("callbackUrl", serverUrl + "/internal/callbacks/exports");

                // 3. Make HTTP Request
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.set("x-internal-export-token", nodeMicroserviceToken);

                HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

                LOGGER.info("Sending export job " + job.getId() + " to Node microservice");
                ResponseEntity<Map> response = restTemplate.postForEntity(
                        nodeMicroserviceUrl + "/internal/exports", request, Map.class);

                if (!response.getStatusCode().is2xxSuccessful()) {
                    throw new RuntimeException("Node service returned: " + response.getStatusCode());
                }
            } else {
                // Dataset or Graph export via Python service
                Map<String, Object> payload = new HashMap<>();
                payload.put("jobId", job.getId());
                payload.put("format", format);
                payload.put("options", exportOptions);
                payload.put("callbackUrl", serverUrl + "/internal/callbacks/exports");
                payload.put("callbackToken", callbackToken);
                payload.put("bucket", downloadBucket);

                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

                LOGGER.info("Sending export job " + job.getId() + " to Python utils microservice: " + pythonUtilsUrl);
                ResponseEntity<Map> response = restTemplate.postForEntity(
                        pythonUtilsUrl + "/chart/export-job", request, Map.class);

                if (!response.getStatusCode().is2xxSuccessful()) {
                    throw new RuntimeException("Python utils service returned: " + response.getStatusCode());
                }
            }

        } catch (Exception e) {
            LOGGER.severe("Failed to submit export job " + job.getId() + ": " + e.getMessage());
            job.setStatus("FAILED");
            job.setErrorMessage("Failed to start export: " + e.getMessage());
            exportJobRepository.save(job);
        }

        return job;
    }
}

