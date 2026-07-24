package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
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
    private final String internalToken;
    private final SketchRepository sketchRepository;
    private final UsersRepository usersRepository;
    private final FileService fileService;
    private final String bucket;

    public ChartController(RestTemplate restTemplate,
                           @Value("${scisketch.utils.url:http://localhost:5001}") String utilsUrl,
                           @Value("${scisketch.utils.token:secret_token}") String internalToken,
                           SketchRepository sketchRepository,
                           UsersRepository usersRepository,
                           FileService fileService,
                           @Value("${s3.bucket:protein-assets}") String bucket) {
        this.restTemplate = restTemplate;
        this.utilsUrl = utilsUrl;
        this.internalToken = internalToken;
        this.sketchRepository = sketchRepository;
        this.usersRepository = usersRepository;
        this.fileService = fileService;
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
            headers.set("x-internal-token", internalToken);

            HttpEntity<Map<String, Object>> requestEntity = new HttpEntity<>(body, headers);

            ResponseEntity<Map> response = restTemplate.postForEntity(targetUrl, requestEntity, Map.class);

            if (response.getStatusCode() == HttpStatus.OK && response.getBody() != null) {
                Map<?, ?> responseBody = response.getBody();
                String imageUrl = (String) responseBody.get("image");
                if (imageUrl != null && projectId != null && !projectId.isBlank()) {
                    String s3Key = null;
                    int keyIndex = imageUrl.indexOf("key=");
                    if (keyIndex != -1) {
                        s3Key = imageUrl.substring(keyIndex + 4);
                    }
                    if (s3Key != null && !s3Key.isBlank()) {
                        Users user = resolveUser(userId);
                        Sketch sketch = resolveSketch(projectId, user);

                        String thumbKey = "sketches/" + userId + "/" + projectId + "/thumbnail.png";
                        sketch.setThumbnailFile(fileService.copyRaw(bucket, s3Key, bucket, thumbKey, user, FileCategory.SKETCH));
                        sketchRepository.save(sketch);
                    }
                }
            }

            return ResponseEntity.status(response.getStatusCode()).body(response.getBody());
        } catch (ResponseStatusException e) {
            LOGGER.severe("Access denied or not found in chart proxy for " + type + ": " + e.getMessage());
            return ResponseEntity.status(e.getStatusCode()).body(Map.of("error", e.getReason() != null ? e.getReason() : e.getMessage()));
        } catch (Exception e) {
            LOGGER.severe("Chart proxy failed for " + type + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private Sketch resolveSketch(String id, Users owner) {
        return sketchRepository.findById(id)
                .filter(s -> s.getOwner().getId().equals(owner.getId()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Sketch not found or access denied"));
    }
}
