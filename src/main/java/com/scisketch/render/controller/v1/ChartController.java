package com.scisketch.render.controller.v1;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileService;
import com.scisketch.render.security.ServiceIdentityTokenService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/chart")
public class ChartController {

    private static final Logger LOGGER = Logger.getLogger(ChartController.class.getName());

    private final RestTemplate restTemplate;
    private final String utilsUrl;
    private final String springServiceSecret;
    private final ServiceIdentityTokenService tokenService;
    private final SketchRepository sketchRepository;
    private final UsersRepository usersRepository;
    private final FileService fileService;
    private final AccessControlService accessControlService;
    private final String bucket;

    public ChartController(RestTemplate restTemplate,
                           @Value("${scisketch.utils.url:http://localhost:5001}") String utilsUrl,
                           @Value("${platform.spring-service.secret}") String springServiceSecret,
                           ServiceIdentityTokenService tokenService,
                           SketchRepository sketchRepository,
                           UsersRepository usersRepository,
                           FileService fileService,
                           AccessControlService accessControlService,
                           @Value("${s3.bucket:protein-assets}") String bucket) {
        this.restTemplate = restTemplate;
        this.utilsUrl = utilsUrl;
        this.springServiceSecret = springServiceSecret;
        this.tokenService = tokenService;
        this.sketchRepository = sketchRepository;
        this.usersRepository = usersRepository;
        this.fileService = fileService;
        this.accessControlService = accessControlService;
        this.bucket = bucket;
    }

    @PostMapping("/{type}/base64")
    public ResponseEntity<?> proxyChart(
            @PathVariable String type,
            @RequestParam(required = false) String projectId,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal String userId) {
        try {
            if (userId == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Unauthorized"));
            }

            String targetUrl = utilsUrl + "/chart/" + type + "/base64";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("x-internal-service-token", tokenService.issue(springServiceSecret, "scisketch-server"));

            HttpEntity<Map<String, Object>> requestEntity = new HttpEntity<>(body, headers);

            FileAsset registeredImage = null;
            ResponseEntity<Map> response = restTemplate.postForEntity(targetUrl, requestEntity, Map.class);

            if (response.getStatusCode() == HttpStatus.OK && response.getBody() != null) {
                Map<?, ?> responseBody = response.getBody();
                String imageUrl = (String) responseBody.get("image");
                if (imageUrl != null) {
                    Users user = resolveUser(userId);
                    // Register every freshly generated chart image as owned by whoever generated
                    // it -- the ONLY point a raw scisketch-platform-written key becomes an owned
                    // FileAsset. Without this, the key was never tracked at all, so anyone could
                    // later reference it in an /exports request (options.key) and Python would
                    // load and re-export it regardless of who actually generated it -- a
                    // confirmed IDOR closed by this registration + ExportService.createExportJob's
                    // FileService.requireOwnedByKey check on the way out.
                    registeredImage = fileService.resolveGraphImageReference(imageUrl, bucket, user);

                    if (projectId != null && !projectId.isBlank()) {
                        String s3Key = null;
                        int keyIndex = imageUrl.indexOf("key=");
                        if (keyIndex != -1) {
                            s3Key = imageUrl.substring(keyIndex + 4);
                        }
                        if (s3Key != null && !s3Key.isBlank()) {
                            Sketch sketch = resolveSketch(projectId, userId);
                            String thumbKey = "sketches/" + userId + "/" + projectId + "/thumbnail.png";
                            sketch.setThumbnailFile(fileService.copyRaw(bucket, s3Key, bucket, thumbKey, user, FileCategory.SKETCH));
                            sketchRepository.save(sketch);
                        }
                    }
                }
            }

            Map<String, Object> out = new java.util.LinkedHashMap<>();
            if (response.getBody() != null) {
                out.putAll((Map<String, Object>) response.getBody());
            }
            // The chart service returns a "?key=" URL that /datasets/image doesn't serve (it is
            // fileId-only); hand the client the tracked file's real download URL instead.
            if (registeredImage != null) {
                out.put("image", "/api/s3/download/" + registeredImage.getId());
            }
            return ResponseEntity.status(response.getStatusCode()).body(out);
        } catch (HttpStatusCodeException e) {
            // Upstream rejected the data (bad column mapping, empty data...) -- don't relay its
            // body, which carries internal hostnames; this is the caller's input problem.
            LOGGER.warning("Chart proxy upstream " + e.getStatusCode() + " for " + type);
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(Map.of("error", "This chart can't be generated from the selected data."));
        } catch (ResponseStatusException e) {
            LOGGER.severe("Access denied or not found in chart proxy for " + type + ": " + e.getMessage());
            return ResponseEntity.status(e.getStatusCode()).body(Map.of("error", e.getReason() != null ? e.getReason() : e.getMessage()));
        } catch (Exception e) {
            LOGGER.severe("Chart proxy failed for " + type + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private Sketch resolveSketch(String id, String userId) {
        accessControlService.requireAccess(ResourceType.SKETCH, id, userId, AccessLevel.EDIT);
        return sketchRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sketch not found"));
    }
}
