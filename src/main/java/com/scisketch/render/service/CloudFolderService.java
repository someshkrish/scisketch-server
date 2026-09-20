package com.scisketch.render.service;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.Users;
import com.scisketch.render.service.cloud.CloudFolder;
import com.scisketch.render.service.cloud.CloudFolderListing;
import com.scisketch.render.service.cloud.CloudFolderNotFoundException;
import com.scisketch.render.service.cloud.CloudStorageProvider;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.regex.Pattern;

/** Server-side folder browsing for providers without a browser-side picker, so no provider token ever reaches the client. */
@Service
public class CloudFolderService {
    private static final Pattern ITEM_ID = Pattern.compile("^[A-Za-z0-9_\\-!.]{1,255}$");

    private final CloudConnectionService connectionService;
    private final List<CloudStorageProvider> providers;

    public CloudFolderService(CloudConnectionService connectionService, List<CloudStorageProvider> providers) {
        this.connectionService = connectionService;
        this.providers = providers;
    }

    /** Creates a folder the user then uses as an export destination; parentId null = drive root. */
    public CloudFolder create(Users user, CloudProvider provider, String parentId, String rawName) {
        if (parentId != null && !parentId.isBlank() && !ITEM_ID.matcher(parentId).matches()) {
            throw new CloudRequestException(400, "CLOUD_FOLDER_INVALID", "Invalid folder");
        }
        String name = sanitizeFolderName(rawName);
        if (name.isEmpty()) {
            throw new CloudRequestException(400, "CLOUD_FOLDER_NAME_INVALID", "Enter a folder name");
        }
        CloudStorageProvider client = providers.stream().filter(p -> p.provider() == provider).findFirst()
                .orElseThrow(() -> new CloudRequestException(400, "CLOUD_PROVIDER_UNSUPPORTED", "Destination unavailable"));
        String token = connectionService.getValidAccessToken(user, provider);
        try {
            return client.createFolder(token, parentId == null || parentId.isBlank() ? null : parentId, name);
        } catch (CloudFolderNotFoundException e) {
            throw notFound(parentId);
        } catch (UnsupportedOperationException e) {
            throw new CloudRequestException(400, "CLOUD_PROVIDER_UNSUPPORTED", "Folder creation is not available");
        }
    }

    /** No parent given: the drive root itself is missing, i.e. the account has never activated this drive (e.g. OneDrive). */
    private static CloudRequestException notFound(String parentId) {
        return parentId == null || parentId.isBlank()
                ? new CloudRequestException(409, "CLOUD_DRIVE_UNAVAILABLE", "This cloud drive is not set up for the account yet")
                : new CloudRequestException(404, "CLOUD_FOLDER_MISSING", "That folder no longer exists");
    }

    static String sanitizeFolderName(String raw) {
        if (raw == null) {
            return "";
        }
        String name = raw.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
        return name.length() > 100 ? name.substring(0, 100).strip() : name;
    }

    public CloudFolderListing list(Users user, CloudProvider provider, String parentId) {
        if (parentId != null && !parentId.isBlank() && !ITEM_ID.matcher(parentId).matches()) {
            throw new CloudRequestException(400, "CLOUD_FOLDER_INVALID", "Invalid folder");
        }
        CloudStorageProvider client = providers.stream().filter(p -> p.provider() == provider).findFirst()
                .orElseThrow(() -> new CloudRequestException(400, "CLOUD_PROVIDER_UNSUPPORTED", "Destination unavailable"));
        String token = connectionService.getValidAccessToken(user, provider);
        try {
            return client.listFolders(token, parentId == null || parentId.isBlank() ? null : parentId);
        } catch (CloudFolderNotFoundException e) {
            throw notFound(parentId);
        } catch (UnsupportedOperationException e) {
            throw new CloudRequestException(400, "CLOUD_PROVIDER_UNSUPPORTED", "Folder browsing is not available");
        }
    }
}
