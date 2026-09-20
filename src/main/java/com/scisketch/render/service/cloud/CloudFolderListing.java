package com.scisketch.render.service.cloud;

import java.util.List;

/** The folder being browsed and its sub-folders (folders only, never files). */
public record CloudFolderListing(CloudFolder current, List<CloudFolder> folders) {
}
