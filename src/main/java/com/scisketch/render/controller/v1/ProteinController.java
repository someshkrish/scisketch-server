package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.ProcessingStatus;
import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ProteinRecentRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.ImageProcessingService;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.PdbMetadataService;
import com.scisketch.render.modal.SourceType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.File;
import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/protein/v1")
public class ProteinController {
    private static final Logger LOGGER = Logger.getLogger(ProteinController.class.getName());

    private final ProteinRecentRepository proteinRecentRepository;
    private final UsersRepository usersRepository;
    private final FileService fileService;
    private final ImageProcessingService imageProcessingService;
    private final PdbMetadataService pdbMetadataService;
    private final CurrentOrgResolver currentOrgResolver;

    public ProteinController(ProteinRecentRepository proteinRecentRepository,
            UsersRepository usersRepository,
            FileService fileService,
            ImageProcessingService imageProcessingService,
            PdbMetadataService pdbMetadataService,
            CurrentOrgResolver currentOrgResolver) {
        this.proteinRecentRepository = proteinRecentRepository;
        this.usersRepository = usersRepository;
        this.fileService = fileService;
        this.imageProcessingService = imageProcessingService;
        this.pdbMetadataService = pdbMetadataService;
        this.currentOrgResolver = currentOrgResolver;
    }

    @PostMapping("/recent")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<?> saveRecent(@RequestParam("pdbId") String pdbId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "id", required = false) String existingId,
            @RequestParam(value = "styleMetadata", required = false) String styleMetadata,
            @RequestParam(value = "sourceType", defaultValue = "PDB_SEARCH") SourceType sourceType,
            @RequestParam(value = "pdbFile", required = false) MultipartFile pdbFile,
            @AuthenticationPrincipal String userId) {
        try {
            LOGGER.info("Saving recent protein: " + pdbId + " (Overwrite: " + existingId + ")");

            Users user = usersRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,
                            "User not found"));

            ProteinRecent recent;
            if (existingId != null && !existingId.isBlank()) {
                recent = proteinRecentRepository.findById(existingId)
                        .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,
                                "Existing protein not found"));

                // Ownership check: never let a user overwrite another user's protein record/files.
                if (recent.getUser() == null || !recent.getUser().getId().equals(userId)) {
                    throw new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,
                            "Existing protein not found");
                }

                // Cleanup old files before overwriting
                fileService.delete(recent.getOriginalImageFile().getId());
                if (recent.getThumbnailFile() != null)
                    fileService.delete(recent.getThumbnailFile().getId());
                if (recent.getIconFile() != null)
                    fileService.delete(recent.getIconFile().getId());
            } else {
                recent = new ProteinRecent();
                recent.setUser(user);
                recent.setOrg(currentOrgResolver.resolveOrgEntity(userId));
            }

            // Always update these if provided (useful for correcting metadata on update)
            recent.setPdbId(pdbId);
            recent.setSourceType(sourceType);
            if (sourceType == SourceType.PDB_SEARCH) {
                recent.setTitle(pdbMetadataService.fetchTitle(pdbId));
            } else {
                recent.setTitle(pdbId); // For file uploads, pdbId is often the filename
            }

            String bucket = "protein-assets";
            String safeImageName = sanitizeFilename(file.getOriginalFilename());
            String key = "original/" + System.currentTimeMillis() + "_" + safeImageName;
            File tempImage = File.createTempFile("protein_", "_" + safeImageName);

            // Save temporarily and upload original image
            file.transferTo(tempImage);
            FileAsset originalImageFile = fileService.uploadFile(bucket, key, tempImage.getAbsolutePath(),
                    tempImage.length(), file.getContentType(), user, FileCategory.PROTEIN);
            java.nio.file.Files.deleteIfExists(tempImage.toPath());

            // Handle PDB File upload if provided
            if (pdbFile != null && !pdbFile.isEmpty()) {
                String safePdbName = sanitizeFilename(pdbFile.getOriginalFilename());
                String pdbKey = "pdb/" + System.currentTimeMillis() + "_" + safePdbName;
                File tempPdb = File.createTempFile("pdb_", "_" + safePdbName);
                pdbFile.transferTo(tempPdb);
                FileAsset pdbFileAsset = fileService.uploadFile(bucket, pdbKey, tempPdb.getAbsolutePath(),
                        tempPdb.length(), pdbFile.getContentType(), user, FileCategory.PROTEIN);
                java.nio.file.Files.deleteIfExists(tempPdb.toPath());
                recent.setPdbFile(pdbFileAsset);
            }

            recent.setOriginalImageFile(originalImageFile);
            recent.setStyleMetadata(styleMetadata);
            recent.setStatus(ProcessingStatus.PROCESSING);

            // saveAndFlush ensures the record is in DB before external processing fetches
            // it
            recent = proteinRecentRepository.saveAndFlush(recent);

            // Trigger synchronous processing to get cropped original back immediately
            ProteinRecent processed = imageProcessingService.processSynchronously(recent.getId(), key, pdbId);
            if (processed != null) {
                recent = processed;
            }

            return ResponseEntity.ok(recent);
        } catch (Exception e) {
            LOGGER.severe("Failed to save protein: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/recent/{id}")
    public ResponseEntity<?> deleteRecent(@PathVariable String id, @AuthenticationPrincipal String userId) {
        try {
            ProteinRecent recent = proteinRecentRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,
                            "Protein not found"));

            // Verification: ensure user owns this protein
            if (!recent.getUser().getId().equals(userId)) {
                return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN).build();
            }

            // Remove the row first: it holds foreign keys to these files, so deleting the files first fails (and the user could never delete a protein).
            java.util.List<String> fileIds = new java.util.ArrayList<>();
            fileIds.add(recent.getOriginalImageFile().getId());
            if (recent.getThumbnailFile() != null) fileIds.add(recent.getThumbnailFile().getId());
            if (recent.getIconFile() != null) fileIds.add(recent.getIconFile().getId());
            if (recent.getPdbFile() != null) fileIds.add(recent.getPdbFile().getId());
            proteinRecentRepository.delete(recent);
            proteinRecentRepository.flush();

            // Cleanup S3 and the file rows
            fileIds.forEach(fileService::delete);

            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            LOGGER.severe("Failed to delete protein: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/recent/{id}")
    public ResponseEntity<?> getRecentStatus(@PathVariable String id,
            @AuthenticationPrincipal String userId) {
        return proteinRecentRepository.findById(id)
                .filter(p -> p.getUser() != null && p.getUser().getId().equals(userId))
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Strips directory components and unsafe characters from a client-supplied filename. */
    private static String sanitizeFilename(String original) {
        if (original == null || original.isBlank()) {
            return "upload.bin";
        }
        String base = java.nio.file.Paths.get(original).getFileName().toString();
        String cleaned = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleaned.isBlank() || cleaned.equals(".") || cleaned.equals("..")) {
            return "upload.bin";
        }
        return cleaned;
    }

    @GetMapping("/list")
    public ResponseEntity<Page<ProteinRecent>> getProteinStructures(
            @AuthenticationPrincipal String userId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) SourceType sourceType) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED,
                        "User not found"));

        Pageable pageable = PageRequest.of(page, size);
        String orgId = currentOrgResolver.resolve(userId);
        if (orgId == null) {
            return ResponseEntity.ok(Page.empty(pageable));
        }
        if (sourceType != null) {
            return ResponseEntity.ok(proteinRecentRepository
                    .findByUserAndOrg_IdAndSourceTypeOrderByCreatedAtDesc(user, orgId, sourceType, pageable));
        }
        return ResponseEntity.ok(proteinRecentRepository.findByUserAndOrg_IdOrderByCreatedAtDesc(user, orgId, pageable));
    }
}
