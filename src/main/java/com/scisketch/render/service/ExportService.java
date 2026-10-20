package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.security.ServiceIdentityTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ExportService {
    private static final Logger LOGGER = Logger.getLogger(ExportService.class.getName());

    private final ExportJobRepository exportJobRepository;
    private final FileService fileService;
    private final SketchContent sketchContent;
    private final SceneGraphImageInliner imageInliner;
    private final FileAssetRepository fileAssetRepository;
    private final EntitlementService entitlementService;
    private final RestTemplate restTemplate;
    private final ServiceIdentityTokenService tokenService;
    private final CurrentOrgResolver currentOrgResolver;
    private final ObjectMapper objectMapper;

    @Value("${export.microservice.url:http://scisketch-node-microservice:4000}")
    private String nodeMicroserviceUrl;

    @Value("${platform.spring-service.secret}")
    private String springServiceSecret;

    @Value("${spring.application.url:http://scisketch-server:8080}")
    private String serverUrl;

    @Value("${SCISKETCH_UTILS_URL:http://scisketch-utils:5001}")
    private String pythonUtilsUrl;

    @Value("${s3.bucket.download:sketch-download}")
    private String downloadBucket;

    @Value("${s3.bucket:protein-assets}")
    private String assetsBucket;

    public ExportService(ExportJobRepository exportJobRepository,
                         FileService fileService,
                         SketchContent sketchContent,
                         SceneGraphImageInliner imageInliner,
                         FileAssetRepository fileAssetRepository,
                         EntitlementService entitlementService,
                         RestTemplate restTemplate,
                         ServiceIdentityTokenService tokenService,
                         CurrentOrgResolver currentOrgResolver) {
        this.exportJobRepository = exportJobRepository;
        this.fileService = fileService;
        this.sketchContent = sketchContent;
        this.imageInliner = imageInliner;
        this.fileAssetRepository = fileAssetRepository;
        this.entitlementService = entitlementService;
        this.restTemplate = restTemplate;
        this.tokenService = tokenService;
        this.currentOrgResolver = currentOrgResolver;
        this.objectMapper = new ObjectMapper();
    }

    public ExportJob createExportJob(Sketch sketch, Users user, String format, List<String> slideIds, Map<String, Object> exportOptions) {
        return createExportJob(sketch, user, format, slideIds, exportOptions, null);
    }

    /** {@code destination} is null for a plain download; otherwise the finished file is delivered to the user's cloud drive. */
    public ExportJob createExportJob(Sketch sketch, Users user, String format, List<String> slideIds,
                                     Map<String, Object> exportOptions,
                                     CloudDestinationService.CloudDestination destination) {
        ExportJob job = new ExportJob();
        job.setSketch(sketch);
        job.setUser(user);
        job.setFormat(format);
        job.setStatus("PENDING");
        if (destination != null) {
            job.setDestination(destination.provider().name());
            job.setCloudFolderId(destination.folderId());
            job.setCloudFolderName(destination.folderName());
        }
        job = exportJobRepository.save(job);

        boolean isSlideExport = !"csv".equalsIgnoreCase(format) && !"png".equalsIgnoreCase(format) && !"jpeg".equalsIgnoreCase(format);

        try {
            if (isSlideExport) {
                // 1. Fetch Scene Graph from S3
                String sceneGraphJson = "{}";
                FileAsset document = sketchContent.forReader(sketch, user.getId()).orElse(null);
                if (document != null) {
                    try (InputStream is = fileService.download(document.getId())) {
                        sceneGraphJson = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
                Map<String, Object> sceneGraph = objectMapper.readValue(sceneGraphJson, Map.class);

                // Phase 10c -- an uploaded image's node stores a short
                // "/s3/download/{fileId}" reference (decision 2's whole point:
                // keep autosaves small). The export renderer runs unauthenticated
                // (node-microservice's own contract) so that reference 403s if
                // sent as-is -- inline the actual bytes as a data: URL in THIS
                // in-memory payload copy only. sceneGraph is never written back
                // to S3 by this method, so the stored file is untouched either way.
                // Inlining is done AS the exporting user: a file id found in the scene graph is
                // only read if that user may read it (FileAccessService). Without the check, a
                // scene graph carrying another user's file id could be exported to read it.
                imageInliner.inline(sceneGraph, user.getId());

                // 2. Prepare Payload
                Map<String, Object> payload = new HashMap<>();
                payload.put("jobId", job.getId());
                payload.put("sketchId", sketch.getId());
                payload.put("sceneGraph", com.scisketch.render.export.konva.LeanPayload.of(sceneGraph, slideIds));
                payload.put("format", format);
                payload.put("slideIds", slideIds);
                
                // Extract and persist export options.
                //
                // Phase 4c -- the caller's entitlement sets the ceiling, and it is
                // resolved HERE rather than trusted from anywhere upstream: the
                // requested dpi arrives straight off the client's request body
                // (ExportController hands `options` through untouched), so it is
                // attacker-controlled input, not a hint. Clamped rather than
                // rejected -- see the reasoning recorded in `## Decisions made`.
                // Note node-microservice's own Zod max(600) still sits underneath
                // this as the safety ceiling; this check is above it, not a
                // replacement for it.
                Entitlement entitlement = entitlementService.resolve(user, currentOrgResolver.resolve(user.getId()));
                int requestedDpi = exportOptions != null && exportOptions.get("dpi") instanceof Number
                        ? ((Number) exportOptions.get("dpi")).intValue() : 150;
                int dpi = entitlement.clampDpi(requestedDpi);
                if (dpi != requestedDpi) {
                    LOGGER.info("Export job " + job.getId() + ": clamped requested dpi " + requestedDpi
                            + " to " + dpi + " for plan " + entitlement.planCode());
                }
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
                // Phase 4d -- decided HERE from the entitlement and sent over the
                // internal-token hop. Never read from the client's own options
                // map: a caller who could set this could unmark their own export.
                options.put("watermark", entitlement.watermarkExports());
                if (pdfQuality != null) {
                    options.put("pdfQuality", pdfQuality);
                }
                payload.put("options", options);

                payload.put("callbackUrl", serverUrl + "/internal/callbacks/exports");

                // 3. Make HTTP Request
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));

                HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

                LOGGER.info("Sending export job " + job.getId() + " to Node microservice");
                ResponseEntity<Map> response = restTemplate.postForEntity(
                        nodeMicroserviceUrl + "/internal/exports", request, Map.class);

                if (!response.getStatusCode().is2xxSuccessful()) {
                    throw new RuntimeException("Node service returned: " + response.getStatusCode());
                }
            } else {
                // Dataset or Graph export via Python service. Options are rebuilt field-by-field
                // from validated input rather than forwarded verbatim -- mirrors the slide-export
                // branch above. The "key" field specifically is validated against an owned
                // FileAsset before being forwarded: without this, any authenticated user could
                // reference ANY key in the shared assets bucket (another user's chart image, or
                // a protein thumbnail) and have Python load and re-export it regardless of who
                // actually generated it -- a confirmed IDOR, closed here.
                Map<String, Object> options = buildValidatedGraphExportOptions(exportOptions, user);

                Map<String, Object> payload = new HashMap<>();
                payload.put("jobId", job.getId());
                payload.put("format", format);
                payload.put("options", options);
                payload.put("callbackUrl", serverUrl + "/internal/callbacks/exports");
                payload.put("bucket", downloadBucket);

                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));
                HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

                LOGGER.info("Sending export job " + job.getId() + " to Python utils microservice: " + pythonUtilsUrl);
                ResponseEntity<Map> response = restTemplate.postForEntity(
                        pythonUtilsUrl + "/chart/export-job", request, Map.class);

                if (!response.getStatusCode().is2xxSuccessful()) {
                    throw new RuntimeException("Python utils service returned: " + response.getStatusCode());
                }
            }

        } catch (Exception e) {
            String reason = startFailureReason(e);
            LOGGER.severe("Failed to submit export job " + job.getId() + ": " + reason);
            job.setStatus("FAILED");
            job.setErrorMessage("Failed to start export: " + reason);
            exportJobRepository.save(job);
        }

        return job;
    }

    /** A short, safe reason: never the upstream response body (a proxy's 502 page is tens of KB of HTML and inlined fonts). */
    private static String startFailureReason(Exception e) {
        if (e instanceof org.springframework.web.client.RestClientResponseException r) {
            return "the render service answered HTTP " + r.getStatusCode().value();
        }
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : (m.length() > 300 ? m.substring(0, 300) + "..." : m);
    }

    /**
     * Rebuilds the options map sent to /chart/export-job from only known, individually
     * validated fields -- csv's name/columns/data, png/jpeg's dpi/colorSpace/filename/key --
     * rather than forwarding the client's raw map verbatim. {@code key} additionally must
     * resolve to a FileAsset owned by {@code user} (see FileService.requireOwnedByKey); an
     * export request referencing a key it doesn't own is rejected -- the exception propagates
     * to createExportJob's outer catch, which marks the job FAILED with the reason, same as
     * any other submission failure.
     */
    private Map<String, Object> buildValidatedGraphExportOptions(Map<String, Object> exportOptions, Users user) {
        Map<String, Object> options = new HashMap<>();
        if (exportOptions == null) {
            return options;
        }
        if (exportOptions.get("dpi") instanceof Number dpi) {
            options.put("dpi", dpi);
        }
        if (exportOptions.get("colorSpace") instanceof String colorSpace) {
            options.put("colorSpace", colorSpace);
        }
        if (exportOptions.get("filename") instanceof String filename) {
            options.put("filename", filename);
        }
        if (exportOptions.get("name") instanceof String name) {
            options.put("name", name);
        }
        if (exportOptions.get("columns") != null) {
            options.put("columns", exportOptions.get("columns"));
        }
        if (exportOptions.get("data") != null) {
            options.put("data", exportOptions.get("data"));
        }
        if (exportOptions.get("key") instanceof String rawKey && !rawKey.isBlank()) {
            String decodedKey = decodeChartKeyReference(rawKey);
            if (decodedKey == null) {
                throw new IllegalArgumentException("Malformed export key reference");
            }
            fileService.requireOwnedByKey(assetsBucket, decodedKey, user.getId());
            options.put("key", rawKey);
        }
        return options;
    }

    /** Mirrors export_job_service.py's own key unwrapping: strips a leading "...key=" prefix
     * (the exact shape a /chart/{type}/base64 response returns) and URL-decodes the remainder. */
    private static String decodeChartKeyReference(String rawKey) {
        int keyIndex = rawKey.indexOf("key=");
        String candidate = keyIndex != -1 ? rawKey.substring(keyIndex + 4) : rawKey;
        try {
            return java.net.URLDecoder.decode(candidate, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
