package com.scisketch.render.controller.v1;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.access.ShareLinkResolution;
import com.scisketch.render.modal.FolderShare;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.ResourceShareLink;
import com.scisketch.render.modal.SharePermission;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.UsersRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for ShareController's own logic --
 * everything else is thin delegation to AccessControlService (already covered
 * there), but resolving an email to a userId before granting is real,
 * non-trivial controller-level behavior worth its own coverage.
 */
class ShareControllerTest {

    private AccessControlService accessControlService;
    private UsersRepository usersRepository;
    private ShareController controller;

    @BeforeEach
    void setUp() {
        accessControlService = mock(AccessControlService.class);
        usersRepository = mock(UsersRepository.class);
        controller = new ShareController(accessControlService, usersRepository);
    }

    private static Users user(String id, String name, String email) {
        Users u = new Users();
        u.setId(id);
        u.setDisplayName(name);
        u.setEmail(email);
        return u;
    }

    @Test
    void shareByEmailResolvesToTheMatchingUserId() {
        when(usersRepository.findByEmailIgnoreCase("ada@example.com"))
                .thenReturn(Optional.of(user("u1", "Ada", "ada@example.com")));
        FolderShare share = new FolderShare();
        share.setId("s1");
        share.setPermission(SharePermission.VIEW);
        when(accessControlService.grantFolderAccess("f1", "owner1", "u1", null, SharePermission.VIEW))
                .thenReturn(share);

        ShareController.ShareRequest request = new ShareController.ShareRequest();
        request.setEmail("ada@example.com");
        request.setPermission("VIEW");
        ResponseEntity<?> resp = controller.shareFolder("owner1", "f1", request);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        verify(accessControlService).grantFolderAccess("f1", "owner1", "u1", null, SharePermission.VIEW);
    }

    @Test
    void shareByAnUnknownEmailIs404NotASilentNoOp() {
        when(usersRepository.findByEmailIgnoreCase("nobody@example.com")).thenReturn(Optional.empty());

        ShareController.ShareRequest request = new ShareController.ShareRequest();
        request.setEmail("nobody@example.com");
        request.setPermission("VIEW");
        ResponseEntity<?> resp = controller.shareFolder("owner1", "f1", request);

        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode());
        verify(accessControlService, never()).grantFolderAccess(any(), any(), any(), any(), any());
    }

    @Test
    void userIdTakesPrecedenceOverEmailWhenBothAreSomehowSet() {
        FolderShare share = new FolderShare();
        share.setId("s1");
        share.setPermission(SharePermission.VIEW);
        when(accessControlService.grantFolderAccess(eq("f1"), eq("owner1"), eq("u2"), isNull(), eq(SharePermission.VIEW)))
                .thenReturn(share);

        ShareController.ShareRequest request = new ShareController.ShareRequest();
        request.setUserId("u2");
        request.setEmail("someone-else@example.com");
        request.setPermission("VIEW");
        controller.shareFolder("owner1", "f1", request);

        verify(accessControlService).grantFolderAccess("f1", "owner1", "u2", null, SharePermission.VIEW);
        verify(usersRepository, never()).findByEmailIgnoreCase(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void listFolderSharesMapsUserAndOrgTargetsDistinctly() {
        Organization acme = new Organization();
        acme.setId("acme");
        acme.setName("Acme Labs");

        FolderShare userShare = new FolderShare();
        userShare.setId("s1");
        userShare.setPermission(SharePermission.VIEW);
        userShare.setSharedWithUser(user("u1", "Ada", "ada@example.com"));
        userShare.setCreatedAt(LocalDateTime.now());

        FolderShare orgShare = new FolderShare();
        orgShare.setId("s2");
        orgShare.setPermission(SharePermission.EDIT);
        orgShare.setSharedWithOrg(acme);
        orgShare.setCreatedAt(LocalDateTime.now());

        when(accessControlService.listFolderShares("f1", "owner1")).thenReturn(List.of(userShare, orgShare));

        ResponseEntity<?> resp = controller.listFolderShares("owner1", "f1");

        List<Map<String, Object>> body = (List<Map<String, Object>>) resp.getBody();
        assertEquals("VIEW", body.get(0).get("permission"));
        Map<String, Object> userDto = (Map<String, Object>) body.get(0).get("user");
        assertEquals("ada@example.com", userDto.get("email"));

        assertEquals("EDIT", body.get(1).get("permission"));
        Map<String, Object> orgDto = (Map<String, Object>) body.get(1).get("org");
        assertEquals("Acme Labs", orgDto.get("name"));
    }

    // ---- Share links -----------------------------------------------------

    @Test
    void getShareLinkReturnsNullWhenGeneralAccessIsOff() {
        when(accessControlService.getActiveShareLink(ResourceType.SKETCH, "s1", "owner1")).thenReturn(null);

        ResponseEntity<?> resp = controller.getSketchShareLink("owner1", "s1");

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNull(resp.getBody());
    }

    @Test
    @SuppressWarnings("unchecked")
    void putShareLinkReturnsTheLinkDtoWithoutTheOrgFieldWhenPublic() {
        ResourceShareLink link = new ResourceShareLink();
        link.setToken("tok123");
        link.setPermission(SharePermission.VIEW);
        link.setCreatedAt(LocalDateTime.now());
        when(accessControlService.createShareLink(ResourceType.SKETCH, "s1", "owner1", SharePermission.VIEW, null))
                .thenReturn(link);

        ShareController.ShareLinkRequest request = new ShareController.ShareLinkRequest();
        request.setPermission("VIEW");
        ResponseEntity<?> resp = controller.putSketchShareLink("owner1", "s1", request);

        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertEquals("tok123", body.get("token"));
        assertEquals("VIEW", body.get("permission"));
        assertFalse(body.containsKey("restrictedToOrg"));
    }

    @Test
    void putShareLinkSurfacesA403WhenExternalSharingIsOff() {
        when(accessControlService.createShareLink(ResourceType.FOLDER, "f1", "owner1", SharePermission.VIEW, null))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "External sharing is off for Acme Labs"));

        ShareController.ShareLinkRequest request = new ShareController.ShareLinkRequest();
        request.setPermission("VIEW");
        ResponseEntity<?> resp = controller.putFolderShareLink("owner1", "f1", request);

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
        assertEquals("External sharing is off for Acme Labs", ((Map<?, ?>) resp.getBody()).get("error"));
    }

    @Test
    void deleteShareLinkDelegatesToRevoke() {
        ResponseEntity<?> resp = controller.deleteSketchShareLink("owner1", "s1");

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        verify(accessControlService).revokeShareLink(ResourceType.SKETCH, "s1", "owner1");
    }

    @Test
    void resolveShareLinkReturnsTheResourceToNavigateTo() {
        when(accessControlService.resolveShareLink("tok", "visitor"))
                .thenReturn(new ShareLinkResolution(ResourceType.SKETCH, "s1", SharePermission.EDIT));

        ResponseEntity<?> resp = controller.resolveShareLink("visitor", "tok");

        Map<?, ?> body = (Map<?, ?>) resp.getBody();
        assertEquals("SKETCH", body.get("resourceType"));
        assertEquals("s1", body.get("resourceId"));
        assertEquals("EDIT", body.get("permission"));
    }

    @Test
    void resolveShareLinkSurfacesA404ForAnUnknownToken() {
        when(accessControlService.resolveShareLink("bad", "visitor"))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "This link is invalid or has been turned off"));

        ResponseEntity<?> resp = controller.resolveShareLink("visitor", "bad");

        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode());
    }
}
