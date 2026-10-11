package com.scisketch.render.service;

import com.scisketch.render.filter.CurrentOrgContext;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.security.S3KeyAccessPolicy;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;

/**
 * Central façade for every stored object: wraps S3Service with the
 * bookkeeping table (FileAsset/"files") that tracks who owns each object,
 * where it lives, and how big it is. Every entity that used to store a raw
 * S3 key now stores a FileAsset relation instead, resolved through here.
 */
@Service
public class FileService {

    private static final double BYTES_PER_MB = 1024.0 * 1024.0;

    private final FileAssetRepository fileAssetRepository;
    private final S3Service s3Service;
    private final S3KeyAccessPolicy s3KeyAccessPolicy;
    private final OrganizationRepository organizationRepository;

    public FileService(FileAssetRepository fileAssetRepository, S3Service s3Service,
            S3KeyAccessPolicy s3KeyAccessPolicy, OrganizationRepository organizationRepository) {
        this.fileAssetRepository = fileAssetRepository;
        this.s3Service = s3Service;
        this.s3KeyAccessPolicy = s3KeyAccessPolicy;
        this.organizationRepository = organizationRepository;
    }

    /** First-time upload of an in-memory blob: writes the S3 object and creates a new FileAsset row. */
    public FileAsset upload(String bucket, String key, byte[] data, String contentType, Users owner,
            FileCategory category) {
        s3KeyAccessPolicy.validateKey(key);
        s3Service.uploadBytes(bucket, key, data, contentType);
        return registerExisting(bucket, key, data.length, contentType, owner, category);
    }

    /** First-time upload from a local temp file: writes the S3 object and creates a new FileAsset row. */
    public FileAsset uploadFile(String bucket, String key, String localFilePath, long sizeBytes, String contentType,
            Users owner, FileCategory category) {
        return uploadFile(bucket, key, localFilePath, sizeBytes, contentType, owner, category, false);
    }

    /** Same as the 7-arg overload but marks the row public — see {@link #copy(FileAsset, String, Users, FileCategory, boolean)}. */
    public FileAsset uploadFile(String bucket, String key, String localFilePath, long sizeBytes, String contentType,
            Users owner, FileCategory category, boolean makePublic) {
        s3KeyAccessPolicy.validateKey(key);
        s3Service.uploadFile(bucket, key, localFilePath);
        return registerExisting(bucket, key, sizeBytes, contentType, owner, category, makePublic);
    }

    /**
     * Overwrites the S3 object behind an EXISTING FileAsset in place (e.g. sketch
     * autosave, dataset re-upload). Refreshes size/contentType/updatedAt on the
     * same row rather than creating a new one.
     */
    public FileAsset update(String fileId, byte[] data, String contentType) {
        FileAsset file = require(fileId);
        s3Service.uploadBytes(file.getBucket(), file.getPath(), data, contentType);
        file.setSizeMb(data.length / BYTES_PER_MB);
        file.setContentType(contentType);
        return fileAssetRepository.save(file);
    }

    public InputStream download(String fileId) {
        FileAsset file = require(fileId);
        return s3Service.downloadFile(file.getBucket(), file.getPath());
    }

    /**
     * Looks up a FileAsset and enforces that the caller owns it — the single
     * ownership check backing every generic, client-facing download endpoint
     * (S3Controller, DatasetController.getImage). Replaces the old key-prefix
     * parsing in S3KeyAccessPolicy now that every object has a real owner.
     */
    public FileAsset requireOwned(String fileId, String userId) {
        FileAsset file = require(fileId);
        checkOwnership(file, userId);
        return file;
    }

    /**
     * Same ownership check as {@link #requireOwned}, but looked up by the object's actual
     * storage location (bucket+key) instead of its FileAsset id -- for callers that only have a
     * raw key to go on, e.g. a chart-export request echoing back a key from an earlier
     * /chart/.../base64 response. An unregistered key means it was never legitimately produced
     * by this service for anyone, so it's rejected as not-found rather than silently trusted;
     * this deliberately never creates a row (unlike {@link #resolveGraphImageReference}, which
     * is a first-time "register whatever key I'm given" operation) -- registration only happens
     * once, at the point a key is actually generated, so this stays a pure ownership check.
     */
    public FileAsset requireOwnedByKey(String bucket, String key, String userId) {
        FileAsset file = fileAssetRepository.findByBucketAndPath(bucket, key)
                .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,
                        "File not found"));
        checkOwnership(file, userId);
        return file;
    }

    private void checkOwnership(FileAsset file, String userId) {
        boolean owns = file.getUser() != null && userId != null && file.getUser().getId().equals(userId);
        if (!file.isPublic() && !owns) {
            throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "Access denied");
        }
    }

    /** Deletes both the S3 object and the FileAsset row. No-op if the fileId is null/unknown. */
    public void delete(String fileId) {
        if (fileId == null || fileId.isBlank()) return;
        fileAssetRepository.findById(fileId).ifPresent(file -> {
            s3Service.deleteFile(file.getBucket(), file.getPath());
            fileAssetRepository.delete(file);
        });
    }

    public String presignedDownloadUrl(String fileId, String filename, String contentType) {
        FileAsset file = require(fileId);
        return s3Service.generatePresignedDownloadUrl(file.getBucket(), file.getPath(), filename, contentType);
    }

    /** Copies an already-tracked object to a new key, creating a new (owner-private) FileAsset row for the copy. */
    public FileAsset copy(FileAsset sourceFile, String destKey, Users owner, FileCategory category) {
        return copy(sourceFile, destKey, owner, category, false);
    }

    /**
     * Copies an already-tracked object to a new key. When {@code makePublic} is true the
     * resulting FileAsset is viewable by any authenticated user regardless of owner —
     * used for published-template thumbnail/demo images, which the template gallery
     * must be able to show to users other than the publisher.
     */
    public FileAsset copy(FileAsset sourceFile, String destKey, Users owner, FileCategory category,
            boolean makePublic) {
        s3KeyAccessPolicy.validateKey(destKey);
        s3Service.copyObject(sourceFile.getBucket(), sourceFile.getPath(), sourceFile.getBucket(), destKey);
        FileAsset copied = registerExisting(sourceFile.getBucket(), destKey, sourceFile.getSizeMb() == null ? 0
                : Math.round(sourceFile.getSizeMb() * BYTES_PER_MB), sourceFile.getContentType(), owner, category);
        if (makePublic) {
            copied.setPublic(true);
            copied = fileAssetRepository.save(copied);
        }
        return copied;
    }

    /**
     * Copies a raw (never-tracked) source object — e.g. a chart-preview PNG written
     * directly by scisketch-utils — to a new key, creating a new FileAsset row for
     * the copy. Size/content-type are read back from S3 via HEAD since the caller
     * never had them (the source was never registered).
     */
    public FileAsset copyRaw(String sourceBucket, String sourceKey, String destBucket, String destKey, Users owner,
            FileCategory category) {
        s3KeyAccessPolicy.validateKey(destKey);
        s3Service.copyObject(sourceBucket, sourceKey, destBucket, destKey);
        var head = s3Service.headObject(destBucket, destKey);
        return registerExisting(destBucket, destKey, head.contentLength(), head.contentType(), owner, category);
    }

    /** Registers an object that another process (node-microservice, scisketch-utils) already wrote to S3. */
    public FileAsset registerExisting(String bucket, String key, long sizeBytes, String contentType, Users owner,
            FileCategory category) {
        return registerExisting(bucket, key, sizeBytes, contentType, owner, category, false);
    }

    /** Same as the 6-arg overload but marks the row public — see {@link #copy(FileAsset, String, Users, FileCategory, boolean)}. */
    public FileAsset registerExisting(String bucket, String key, long sizeBytes, String contentType, Users owner,
            FileCategory category, boolean makePublic) {
        FileAsset file = new FileAsset();
        file.setBucket(bucket);
        file.setPath(key);
        file.setSizeMb(sizeBytes / BYTES_PER_MB);
        file.setContentType(contentType);
        file.setUser(owner);
        file.setCategory(category);
        file.setPublic(makePublic);
        // Stamped from the request's active workspace (see CurrentOrgContext) --
        // this is what StorageController's per-workspace usage rollup sums over.
        // Null for anything created off the request thread (an internal/async
        // callback with no CurrentOrgContext set, e.g. an export result) rather
        // than throwing; such files are either excluded from storage counting
        // already (EXPORT) or inherit their org from a parent resource instead.
        String activeOrgId = CurrentOrgContext.get();
        if (activeOrgId != null) {
            organizationRepository.findById(activeOrgId).ifPresent(file::setOrg);
        }
        return fileAssetRepository.save(file);
    }

    /**
     * Refreshes size/contentType on an existing FileAsset row without touching S3 —
     * used when another process already overwrote the object at the same key
     * (e.g. an async thumbnail re-render) and only the bookkeeping needs updating.
     */
    public FileAsset updateMetadata(String fileId, long sizeBytes, String contentType) {
        FileAsset file = require(fileId);
        file.setSizeMb(sizeBytes / BYTES_PER_MB);
        file.setContentType(contentType);
        return fileAssetRepository.save(file);
    }

    /**
     * Resolves a Graph.imageFile reference from a client-supplied "image" value that
     * may be a bare fileId (steady state — the client echoes back what buildItemsList
     * gave it) or a "...?key=<key>" URL pointing at a raw, not-yet-tracked object (the
     * chart-base64 flow: scisketch-platform writes the PNG and returns that URL shape, and
     * this is the point it gets registered as an owned file). Returns
     * null for null/blank/unrecognized input rather than throwing, since this is
     * user-supplied data being merged into an entity, not a security-checked read.
     */
    public FileAsset resolveGraphImageReference(String rawValue, String defaultBucket, Users owner) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        // The chart/graph APIs hand the client "/api/s3/download/{fileId}" -- accept that (and
        // "?fileId=") back so a client round-trip doesn't null out the stored image.
        String refId = null;
        int dl = rawValue.indexOf("/s3/download/");
        if (dl != -1) {
            refId = rawValue.substring(dl + "/s3/download/".length());
        } else if (rawValue.contains("fileId=")) {
            refId = rawValue.substring(rawValue.indexOf("fileId=") + "fileId=".length());
        }
        if (refId != null) {
            int end = refId.indexOf('&');
            if (end != -1) refId = refId.substring(0, end);
            return fileAssetRepository.findById(refId).orElse(null);
        }
        int keyIndex = rawValue.indexOf("key=");
        if (keyIndex != -1) {
            String key;
            try {
                key = java.net.URLDecoder.decode(rawValue.substring(keyIndex + 4), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) {
                return null;
            }
            if (key.isBlank()) {
                return null;
            }
            try {
                var head = s3Service.headObject(defaultBucket, key);
                return registerExisting(defaultBucket, key, head.contentLength(), head.contentType(), owner,
                        FileCategory.GRAPH);
            } catch (Exception e) {
                return null;
            }
        }
        return fileAssetRepository.findById(rawValue).orElse(null);
    }

    private FileAsset require(String fileId) {
        return fileAssetRepository.findById(fileId)
                .orElseThrow(() -> new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,
                        "File not found"));
    }
}
