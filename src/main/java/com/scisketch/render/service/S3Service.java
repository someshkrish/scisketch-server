package com.scisketch.render.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;

import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.nio.file.Paths;
import java.util.logging.Logger;

@Service
public class S3Service {
    private static final Logger LOGGER = Logger.getLogger(S3Service.class.getName());

    private final S3Client s3Client;
    private final software.amazon.awssdk.services.s3.presigner.S3Presigner s3Presigner;

    @Value("${s3.bucket:protein-assets}")
    private String defaultBucket;

    @Value("${s3.bucket.download:sketch-download}")
    private String downloadBucket;

    public S3Service(S3Client s3Client, software.amazon.awssdk.services.s3.presigner.S3Presigner s3Presigner) {
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
    }

    @PostConstruct
    public void initBuckets() {
        LOGGER.info("Initializing S3 buckets: " + defaultBucket + ", " + downloadBucket);
        ensureBucket(defaultBucket);
        ensureBucket(downloadBucket);
    }

    private void ensureBucket(String bucketName) {
        try {
            s3Client.createBucket(b -> b.bucket(bucketName));
        } catch (Exception ignored) {
            // bucket already exists — safe to ignore
        }
    }

    /** Upload a local file to S3. */
    public void uploadFile(String bucketName, String key, String localFilePath) {
        ensureBucket(bucketName);
        PutObjectRequest req = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .contentType("application/octet-stream")
                .build();
        s3Client.putObject(req, RequestBody.fromFile(Paths.get(localFilePath)));
    }

    /**
     * Upload raw bytes to S3 — used for scene-graph JSON blobs that are
     * already in memory and don't need a temp file.
     */
    public void uploadBytes(String bucketName, String key, byte[] data, String contentType) {
        ensureBucket(bucketName);
        PutObjectRequest req = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .contentType(contentType)
                .contentLength((long) data.length)
                .build();
        s3Client.putObject(req, RequestBody.fromBytes(data));
    }

    public InputStream downloadFile(String bucketName, String key) {
        ResponseInputStream<GetObjectResponse> object = s3Client.getObject(
                GetObjectRequest.builder()
                        .bucket(bucketName)
                        .key(key)
                        .build());
        return object;
    }

    public void deleteFile(String bucketName, String key) {
        if (key == null || key.isBlank()) return;
        s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .build());
    }

    /** Fetches size/content-type metadata for an object without downloading its body. */
    public HeadObjectResponse headObject(String bucketName, String key) {
        return s3Client.headObject(HeadObjectRequest.builder().bucket(bucketName).key(key).build());
    }

    public void copyObject(String sourceBucket, String sourceKey, String destBucket, String destKey) {
        ensureBucket(destBucket);
        s3Client.copyObject(CopyObjectRequest.builder()
                .copySource(sourceBucket + "/" + sourceKey)
                .destinationBucket(destBucket)
                .destinationKey(destKey)
                .build());
    }

    public String generatePresignedDownloadUrl(String bucketName, String key, String filename, String contentType) {
        software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest presignRequest = 
            software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest.builder()
                .signatureDuration(java.time.Duration.ofMinutes(15))
                .getObjectRequest(b -> b.bucket(bucketName).key(key)
                    .responseContentDisposition("attachment; filename=\"" + filename + "\"")
                    .responseContentType(contentType))
                .build();
                
        return s3Presigner.presignGetObject(presignRequest).url().toString();
    }
}
