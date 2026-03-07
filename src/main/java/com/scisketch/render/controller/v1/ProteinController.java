package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.ProcessingStatus;
import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ProteinRecentRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.ImageProcessingService;
import com.scisketch.render.service.S3Service;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

@RestController
@RequestMapping("/protein/v1")
public class ProteinController {
    private static final Logger LOGGER = Logger.getLogger(ProteinController.class.getName());

    private final ProteinRecentRepository proteinRecentRepository;
    private final UsersRepository usersRepository;
    private final S3Service s3Service;
    private final ImageProcessingService imageProcessingService;

    public ProteinController(ProteinRecentRepository proteinRecentRepository,
            UsersRepository usersRepository,
            S3Service s3Service,
            ImageProcessingService imageProcessingService) {
        this.proteinRecentRepository = proteinRecentRepository;
        this.usersRepository = usersRepository;
        this.s3Service = s3Service;
        this.imageProcessingService = imageProcessingService;
    }

    @PostMapping("/recent")
    public ResponseEntity<?> saveRecent(@RequestParam("pdbId") String pdbId,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal String userId) {
        try {
            if (userId == null || "anonymousUser".equals(userId))
                userId = "guest-user-id";
            LOGGER.info("Saving recent protein for user: " + userId + ", pdbId: " + pdbId);

            String finalUserId = userId;
            Users user = usersRepository.findById(userId).orElseGet(() -> {
                try {
                    Users guest = new Users(finalUserId, "Guest User", "guest@example.com");
                    return usersRepository.save(guest);
                } catch (Exception e) {
                    // If concurrent save failed, it should exist now
                    return usersRepository.findById(finalUserId)
                            .orElseThrow(() -> new RuntimeException("Failed to get guest user"));
                }
            });
            String bucket = "protein-assets";
            String key = "original/" + System.currentTimeMillis() + "_" + file.getOriginalFilename();
            String tempFilePath = "/tmp/" + file.getOriginalFilename();

            // Save temporarily and upload
            file.transferTo(new File(tempFilePath));
            s3Service.uploadFile(bucket, key, tempFilePath);

            // Create record
            ProteinRecent recent = new ProteinRecent();
            recent.setPdbId(pdbId);
            recent.setOriginalImageKey(key);
            recent.setStatus(ProcessingStatus.PROCESSING);
            recent.setUser(user);
            recent = proteinRecentRepository.save(recent);

            // Trigger async processing
            imageProcessingService.processAsynchronously(recent.getId(), key, pdbId);

            return ResponseEntity.ok(Map.of("id", recent.getId(), "status", recent.getStatus()));
        } catch (Exception e) {
            LOGGER.severe("Failed to save recent protein: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/recent/{id}")
    public ResponseEntity<?> getRecentStatus(@PathVariable String id) {
        return proteinRecentRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/recent")
    public ResponseEntity<List<ProteinRecent>> getRecents(@AuthenticationPrincipal String userId) {
        if (userId == null || "anonymousUser".equals(userId))
            userId = "guest-user-id";

        String finalUserId = userId;
        Users user = usersRepository.findById(userId).orElseGet(() -> {
            try {
                Users guest = new Users(finalUserId, "Guest User", "guest@example.com");
                return usersRepository.save(guest);
            } catch (Exception e) {
                return usersRepository.findById(finalUserId)
                        .orElseThrow(() -> new RuntimeException("Failed to get guest user"));
            }
        });

        return ResponseEntity.ok(proteinRecentRepository.findByUserOrderByCreatedAtDesc(user));
    }
}
