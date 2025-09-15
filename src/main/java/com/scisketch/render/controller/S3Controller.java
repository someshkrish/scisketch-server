package com.scisketch.render.controller;

import com.scisketch.render.service.S3Service;
import org.springframework.core.io.InputStreamResource;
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

    public S3Controller(S3Service s3Service) {
        this.s3Service = s3Service;
    }

    // Upload endpoint
    @PostMapping("/upload")
    public String upload(@RequestParam("file") MultipartFile file) {
        try {
            String bucket = "test-bucket";
            String key = file.getOriginalFilename();
            String tempFilePath = "/tmp/" + key;

            // Save file temporarily
            file.transferTo(new java.io.File(tempFilePath));

            // Upload to MinIO
            s3Service.uploadFile(bucket, key, tempFilePath);

            return "Upload successful: " + key;
        } catch (Exception e) {
            return "Upload failed: " + e.getMessage();
        }
    }

    // Download endpoint
    @GetMapping("/download/{filename}")
    public ResponseEntity<InputStreamResource> download(@PathVariable String filename) {
        try {
            String bucket = "test-bucket";

            InputStream s3Stream = s3Service.downloadFile(bucket, filename);

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(new InputStreamResource(s3Stream));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }
}

