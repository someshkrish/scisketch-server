package com.scisketch.render.controller;

import com.scisketch.render.service.S3Service;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;

@RestController
@RequestMapping("/s3")
public class S3Controller {

    private final S3Service s3Service;
    private final String defaultBucket;

    public S3Controller(S3Service s3Service, @Value("${s3.bucket:protein-assets}") String defaultBucket) {
        this.s3Service = s3Service;
        this.defaultBucket = defaultBucket;
    }

    // Upload endpoint
    @PostMapping("/upload")
    public String upload(@RequestParam("file") MultipartFile file) {
        try {
            String key = file.getOriginalFilename();
            String tempFilePath = "/tmp/" + key;

            // Save file temporarily
            file.transferTo(new java.io.File(tempFilePath));

            // Upload to MinIO
            s3Service.uploadFile(defaultBucket, key, tempFilePath);

            return "Upload successful: " + key;
        } catch (Exception e) {
            return "Upload failed: " + e.getMessage();
        }
    }

    // Download endpoint
    @GetMapping("/download/**")
    public ResponseEntity<InputStreamResource> download(HttpServletRequest request) {
        try {
            String key = request.getRequestURI()
                    .substring(request.getRequestURI().indexOf("/s3/download/") + "/s3/download/".length());
            key = java.net.URLDecoder.decode(key, java.nio.charset.StandardCharsets.UTF_8);

            InputStream s3Stream = s3Service.downloadFile(defaultBucket, key);

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "inline; filename=\"" + key.substring(key.lastIndexOf('/') + 1) + "\"")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(new InputStreamResource(s3Stream));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }
}
