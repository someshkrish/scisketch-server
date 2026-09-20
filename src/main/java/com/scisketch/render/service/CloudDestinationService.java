package com.scisketch.render.service;

import com.scisketch.render.modal.CloudExportTarget;
import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.CloudExportTargetRepository;
import com.scisketch.render.repository.CloudStorageConnectionRepository;
import com.scisketch.render.service.cloud.CloudStorageProvider;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Decides, at export-request time, where a cloud export will land: validates the destination,
 * requires a connection, and resolves the folder (request > this format's saved target >
 * another format's saved target for the same sketch/provider). Everything is scoped to the caller.
 */
@Service
public class CloudDestinationService {
    /** Drive ids are [A-Za-z0-9_-]; OneDrive item ids add '!' and '.'. */
    private static final Pattern FOLDER_ID = Pattern.compile("^[A-Za-z0-9_\\-!.]{1,255}$");
    private static final int FOLDER_NAME_MAX = 255;

    public record CloudDestination(CloudProvider provider, String folderId, String folderName) {
    }

    private final CloudExportTargetRepository targetRepository;
    private final CloudStorageConnectionRepository connectionRepository;
    private final List<CloudStorageProvider> providers;

    public CloudDestinationService(CloudExportTargetRepository targetRepository,
                                   CloudStorageConnectionRepository connectionRepository,
                                   List<CloudStorageProvider> providers) {
        this.targetRepository = targetRepository;
        this.connectionRepository = connectionRepository;
        this.providers = providers;
    }

    /** Empty for a plain download. */
    @SuppressWarnings("unchecked")
    public Optional<CloudDestination> resolve(Sketch sketch, Users user, String format,
                                              String destinationRaw, Object cloudFolderRaw) {
        if (destinationRaw == null || destinationRaw.isBlank()
                || "DOWNLOAD".equalsIgnoreCase(destinationRaw)) {
            return Optional.empty();
        }
        CloudProvider provider;
        try {
            provider = CloudProvider.valueOf(destinationRaw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new CloudRequestException(400, "CLOUD_DESTINATION_INVALID", "Unknown export destination");
        }
        if (providers.stream().noneMatch(p -> p.provider() == provider)) {
            throw new CloudRequestException(400, "CLOUD_PROVIDER_UNSUPPORTED", "This destination is not available yet");
        }
        if (connectionRepository.findByUserAndProvider(user, provider).isEmpty()) {
            throw new CloudRequestException(409, "CLOUD_NOT_CONNECTED", "Connect this cloud account first");
        }

        String formatKey = format.toLowerCase(Locale.ROOT);

        if (cloudFolderRaw instanceof Map<?, ?> folder) {
            Object id = ((Map<String, Object>) folder).get("id");
            Object name = ((Map<String, Object>) folder).get("name");
            if (!(id instanceof String folderId) || !FOLDER_ID.matcher(folderId).matches()) {
                throw new CloudRequestException(400, "CLOUD_FOLDER_INVALID", "Invalid folder");
            }
            String folderName = name instanceof String s ? truncate(s.strip()) : null;
            return Optional.of(new CloudDestination(provider, folderId, folderName));
        }

        Optional<CloudExportTarget> own = targetRepository
                .findBySketchAndUserAndProviderAndFormat(sketch, user, provider, formatKey);
        if (own.isPresent()) {
            return Optional.of(fromTarget(provider, own.get()));
        }
        return targetRepository.findBySketchAndUserAndProvider(sketch, user, provider).stream()
                .findFirst()
                .map(t -> fromTarget(provider, t))
                .or(() -> {
                    throw new CloudRequestException(409, "CLOUD_FOLDER_REQUIRED", "Choose a destination folder");
                });
    }

    private static CloudDestination fromTarget(CloudProvider provider, CloudExportTarget t) {
        return new CloudDestination(provider, t.getCloudFolderId(), t.getCloudFolderName());
    }

    private static String truncate(String s) {
        return s.length() > FOLDER_NAME_MAX ? s.substring(0, FOLDER_NAME_MAX) : s;
    }
}
