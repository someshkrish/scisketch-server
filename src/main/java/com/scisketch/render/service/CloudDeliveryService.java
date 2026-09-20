package com.scisketch.render.service;

import com.scisketch.render.modal.CloudExportTarget;
import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.CloudExportTargetRepository;
import com.scisketch.render.repository.ExportJobRepository;
import com.scisketch.render.service.cloud.CloudFile;
import com.scisketch.render.service.cloud.CloudFileNotFoundException;
import com.scisketch.render.service.cloud.CloudFolderNotFoundException;
import com.scisketch.render.service.cloud.CloudOverwriteRejectedException;
import com.scisketch.render.service.cloud.CloudStorageProvider;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Moves a finished export from the S3 relay copy into the user's Drive/OneDrive. Runs after the
 * platform's completion callback has already returned (see InternalCallbackController), and
 * deliberately holds no DB transaction while talking to the provider. First delivery for a
 * (sketch, user, provider, format) creates a file; later ones overwrite it in place.
 */
@Service
public class CloudDeliveryService {
    private static final Logger LOGGER = Logger.getLogger(CloudDeliveryService.class.getName());
    public static final String DELIVERING = "DELIVERING";

    private final ExportJobRepository exportJobRepository;
    private final CloudExportTargetRepository targetRepository;
    private final CloudConnectionService cloudConnectionService;
    private final FileService fileService;
    private final Map<CloudProvider, CloudStorageProvider> providers;

    public CloudDeliveryService(ExportJobRepository exportJobRepository,
                                CloudExportTargetRepository targetRepository,
                                CloudConnectionService cloudConnectionService,
                                FileService fileService,
                                List<CloudStorageProvider> providers) {
        this.exportJobRepository = exportJobRepository;
        this.targetRepository = targetRepository;
        this.cloudConnectionService = cloudConnectionService;
        this.fileService = fileService;
        this.providers = providers.stream()
                .collect(Collectors.toMap(CloudStorageProvider::provider, Function.identity()));
    }

    @Async
    public void deliverAsync(String jobId) {
        deliver(jobId);
    }

    public void deliver(String jobId) {
        ExportJob job = exportJobRepository.findWithAssociationsById(jobId).orElse(null);
        if (job == null || !DELIVERING.equals(job.getStatus())) {
            return;
        }
        Users user = job.getUser();
        Sketch sketch = job.getSketch();
        CloudProvider provider = null;
        try {
            provider = CloudProvider.valueOf(job.getDestination());
            CloudStorageProvider client = providers.get(provider);
            if (client == null) {
                throw new CloudRequestException(400, "CLOUD_PROVIDER_UNSUPPORTED", "Destination unavailable");
            }

            byte[] data;
            try (InputStream in = fileService.download(job.getResultFile().getId())) {
                data = in.readAllBytes();
            }
            String accessToken = cloudConnectionService.getValidAccessToken(user, provider);

            String format = job.getFormat().toLowerCase(Locale.ROOT);
            String contentType = job.getContentType();
            boolean convert = provider == CloudProvider.GOOGLE_DRIVE && "pptx".equals(format);
            String name = fileName(sketch, job.getResultFilename(), convert);
            String folderId = job.getCloudFolderId();

            Optional<CloudExportTarget> existing =
                    targetRepository.findBySketchAndUserAndProviderAndFormat(sketch, user, provider, format);
            String previousFileId = existing
                    .filter(t -> t.getCloudFileId() != null && folderId.equals(t.getCloudFolderId()))
                    .map(CloudExportTarget::getCloudFileId).orElse(null);

            CloudFile delivered = null;
            boolean rejected = false;
            if (previousFileId != null) {
                try {
                    delivered = client.overwrite(accessToken, previousFileId, contentType, data);
                } catch (CloudFileNotFoundException e) {
                    LOGGER.info("Export job " + jobId + ": previous cloud file is gone, creating a new one");
                } catch (CloudOverwriteRejectedException e) {
                    rejected = true;
                    LOGGER.info("Export job " + jobId + ": in-place update rejected, creating a new file");
                }
            }
            if (delivered == null) {
                delivered = client.create(accessToken, folderId, name, contentType, data, convert);
                if (rejected) {
                    client.trashQuietly(accessToken, previousFileId);
                }
            }

            saveTarget(existing.orElse(null), sketch, user, provider, format, job, delivered);
            job.setExternalFileUrl(delivered.webUrl());
            job.setStatus("COMPLETED");
            job.setCompletedAt(LocalDateTime.now());
            exportJobRepository.save(job);
        } catch (CloudFolderNotFoundException e) {
            forgetFolder(sketch, user, provider);
            fail(job, "CLOUD_FOLDER_MISSING", "The destination folder no longer exists. Choose a folder again.");
        } catch (CloudRequestException e) {
            fail(job, e.getCode(), e.getMessage());
        } catch (ResponseStatusException e) {
            String reason = e.getReason();
            fail(job, reason != null && reason.startsWith("CLOUD_") ? reason : "CLOUD_DELIVERY_FAILED",
                    "Couldn't reach your cloud account. Reconnect it and try again.");
        } catch (Exception e) {
            LOGGER.severe("Cloud delivery failed for export job " + jobId + ": " + e.getClass().getSimpleName());
            fail(job, "CLOUD_DELIVERY_FAILED", "Couldn't save the export to your cloud account.");
        }
    }

    private void saveTarget(CloudExportTarget existing, Sketch sketch, Users user, CloudProvider provider,
                            String format, ExportJob job, CloudFile delivered) {
        CloudExportTarget target = existing != null ? existing : new CloudExportTarget();
        target.setSketch(sketch);
        target.setUser(user);
        target.setProvider(provider);
        target.setFormat(format);
        target.setCloudFolderId(job.getCloudFolderId());
        target.setCloudFolderName(job.getCloudFolderName());
        target.setCloudFileId(delivered.id());
        target.setCloudFileName(delivered.name());
        targetRepository.save(target);

        // One folder per (sketch, user, provider): if this delivery changed it, point the other
        // formats at the new folder and drop their file ids so their next export creates fresh files.
        for (CloudExportTarget sibling : targetRepository.findBySketchAndUserAndProvider(sketch, user, provider)) {
            if (!sibling.getFormat().equals(format)
                    && !job.getCloudFolderId().equals(sibling.getCloudFolderId())) {
                sibling.setCloudFolderId(job.getCloudFolderId());
                sibling.setCloudFolderName(job.getCloudFolderName());
                sibling.setCloudFileId(null);
                sibling.setCloudFileName(null);
                targetRepository.save(sibling);
            }
        }
    }

    private void forgetFolder(Sketch sketch, Users user, CloudProvider provider) {
        if (provider != null) {
            targetRepository.deleteAll(targetRepository.findBySketchAndUserAndProvider(sketch, user, provider));
        }
    }

    private void fail(ExportJob job, String code, String message) {
        job.setStatus("FAILED");
        job.setCloudErrorCode(code);
        job.setErrorMessage(message);
        job.setCompletedAt(LocalDateTime.now());
        exportJobRepository.save(job);
    }

    static String fileName(Sketch sketch, String resultFilename, boolean nativeConversion) {
        String base = sketch != null && sketch.getName() != null ? sketch.getName() : "";
        base = base.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
        if (base.length() > 100) {
            base = base.substring(0, 100).strip();
        }
        if (base.isEmpty()) {
            base = "SciSketch export";
        }
        if (nativeConversion) {
            return base;
        }
        int dot = resultFilename == null ? -1 : resultFilename.lastIndexOf('.');
        String ext = dot >= 0 ? resultFilename.substring(dot + 1) : "";
        return ext.isEmpty() ? base : base + "." + ext;
    }
}
