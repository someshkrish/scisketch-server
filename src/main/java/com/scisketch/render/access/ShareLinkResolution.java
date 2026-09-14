package com.scisketch.render.access;

import com.scisketch.render.modal.SharePermission;

/** Result of resolving a share-link token -- see AccessControlService.resolveShareLink.
 * The client uses this to navigate into the resource; the actual access check on every
 * subsequent request still goes through the normal share rows this resolution provisioned. */
public record ShareLinkResolution(ResourceType resourceType, String resourceId, SharePermission permission) {
}
