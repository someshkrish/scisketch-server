package com.scisketch.render.controller;

import com.scisketch.render.filter.access.GuestAccessible;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.FileAccessService;
import com.scisketch.render.service.FileService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/s3")
public class S3Controller {

    private final FileService fileService;
    private final FileAccessService fileAccessService;
    private final UsersRepository usersRepository;
    private final FileAssetRepository fileAssetRepository;
    private final String defaultBucket;

    public S3Controller(FileService fileService,
                        FileAccessService fileAccessService,
                        UsersRepository usersRepository,
                        FileAssetRepository fileAssetRepository,
                        @Value("${s3.bucket:protein-assets}") String defaultBucket) {
        this.fileService = fileService;
        this.fileAccessService = fileAccessService;
        this.usersRepository = usersRepository;
        this.fileAssetRepository = fileAssetRepository;
        this.defaultBucket = defaultBucket;
    }

    // Upload endpoint
    @PostMapping("/upload")
    public ResponseEntity<?> upload(@AuthenticationPrincipal String userId,
                                    @RequestParam("file") MultipartFile file) {
        try {
            Users user = usersRepository.findById(userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));

            // Never trust the client filename for the object key or temp path — sanitise and scope
            // the object under the caller's own namespace so uploads can't clobber other keys.
            String safeName = sanitizeFilename(file.getOriginalFilename());
            String key = "uploads/" + userId + "/" + UUID.randomUUID() + "_" + safeName;

            Path tempFile = Paths.get(System.getProperty("java.io.tmpdir"))
                    .resolve(UUID.randomUUID() + "_" + safeName);
            file.transferTo(tempFile.toFile());

            FileAsset uploaded = fileService.uploadFile(defaultBucket, key, tempFile.toString(),
                    java.nio.file.Files.size(tempFile), file.getContentType(), user, FileCategory.UPLOAD);
            java.nio.file.Files.deleteIfExists(tempFile);

            return ResponseEntity.ok(java.util.Map.of("fileId", uploaded.getId()));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                    .body(java.util.Map.of("error", e.getReason() != null ? e.getReason() : "Upload failed"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError()
                    .body(java.util.Map.of("error", "Upload failed"));
        }
    }

    // Lists the caller's own uploaded images, most recent first — lets the
    // Uploads panel offer reuse instead of forcing a fresh upload every time.
    //
    // Pagination: with ?page=N (0-based) the response is a Spring Page (content, totalElements,
    // totalPages, ...) of ?size= items (default 12, max 50) with an optional ?search= on the file
    // name, the same shape as the other paginated lists. WITHOUT ?page the legacy unpaged array is
    // returned, because the existing UploadsPanel still reads a bare array; that shape is kept so
    // that client keeps working until it is moved to the paged form, then it can be removed.
    @GetMapping("/uploads")
    public ResponseEntity<?> listUploads(@AuthenticationPrincipal String userId,
                                         @RequestParam(required = false) Integer page,
                                         @RequestParam(defaultValue = "12") int size,
                                         @RequestParam(required = false) String search) {
        if (page == null) {
            List<FileAsset> files = fileAssetRepository
                    .findByUser_IdAndCategoryOrderByCreatedAtDesc(userId, FileCategory.UPLOAD);
            return ResponseEntity.ok(files.stream().map(this::toUploadDto).toList());
        }
        int pageSize = size < 1 ? 12 : Math.min(size, 50);
        String like = null;
        if (search != null && !search.isBlank()) {
            String t = search.trim();
            like = "%" + (t.length() > 100 ? t.substring(0, 100) : t).toLowerCase(java.util.Locale.ROOT) + "%";
        }
        org.springframework.data.domain.Page<FileAsset> result = fileAssetRepository.pageByUserAndCategory(
                userId, FileCategory.UPLOAD, like,
                org.springframework.data.domain.PageRequest.of(Math.max(0, page), pageSize));
        return ResponseEntity.ok(result.map(this::toUploadDto));
    }

    private java.util.Map<String, Object> toUploadDto(FileAsset f) {
        return java.util.Map.<String, Object>of(
                "fileId", f.getId(),
                "name", displayFilename(f.getPath()),
                "contentType", f.getContentType() == null ? "" : f.getContentType(),
                "sizeMb", f.getSizeMb() == null ? 0 : f.getSizeMb(),
                "createdAt", f.getCreatedAt() == null ? "" : f.getCreatedAt().toString());
    }

    // Download endpoint — resolves a fileId to its stored object, checking read access
    // (FileAccessService.requireReadable: public, owner, or contained in a sketch shared with the caller).
    // GuestAccessible so an anonymous caller can still reach public files (e.g. a published
    // template's thumbnail) -- FileAccessService.requireReadable below still 403s a non-public file
    // for a null/mismatched userId, so this doesn't widen what's actually downloadable.
    @GuestAccessible
    @GetMapping("/download/{fileId}")
    public ResponseEntity<InputStreamResource> download(@AuthenticationPrincipal String userId,
                                                        @PathVariable String fileId) {
        try {
            // Owner, public file, or a file inside a sketch the caller can VIEW -- see FileAccessService.
            FileAsset file = fileAccessService.requireReadable(fileId, userId);
            InputStream s3Stream = fileService.download(fileId);

            String filename = file.getPath().substring(file.getPath().lastIndexOf('/') + 1);
            MediaType contentType = file.getContentType() != null
                    ? MediaType.parseMediaType(file.getContentType())
                    : MediaType.APPLICATION_OCTET_STREAM;

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                    .contentType(contentType)
                    .body(new InputStreamResource(s3Stream));
        } catch (ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode()).build();
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    /** Recovers a human-readable name from an "uploads/{userId}/{uuid}_{safeName}" key. */
    private static String displayFilename(String path) {
        if (path == null) return "upload";
        String base = path.substring(path.lastIndexOf('/') + 1);
        int underscoreAfterUuid = base.indexOf('_');
        if (underscoreAfterUuid == 36 && base.length() > 37) {
            return base.substring(37);
        }
        return base;
    }

    /** Strips any directory component and unsafe characters from a client-supplied filename. */
    private static String sanitizeFilename(String original) {
        if (original == null || original.isBlank()) {
            return "upload.bin";
        }
        // Keep only the final path element, then whitelist safe characters.
        String base = Paths.get(original).getFileName().toString();
        String cleaned = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleaned.isBlank() || cleaned.equals(".") || cleaned.equals("..")) {
            return "upload.bin";
        }
        return cleaned;
    }
}
