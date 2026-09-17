package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.MembershipRole;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FileAssetRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.service.InvitationService;
import com.scisketch.render.service.NotificationService;
import com.scisketch.render.service.OrganizationService;
import com.scisketch.render.service.PlanCatalog;
import com.scisketch.render.service.PlanDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for OrganizationController --
 * matching the client contract exactly (see the implementation plan), plus
 * the access model added on top per explicit request: every endpoint except
 * /me/memberships requires OWNER or ADMIN (a plain MEMBER is fully locked
 * out, not just the settings/plan detail — "the organization should not be
 * listed to the normal user"), and only OWNER may change a member's role.
 */
class OrganizationControllerTest {

    private OrganizationRepository organizationRepository;
    private OrgMembershipRepository orgMembershipRepository;
    private OrgStaffRepository orgStaffRepository;
    private FileAssetRepository fileAssetRepository;
    private PlanCatalog planCatalog;
    private InvitationService invitationService;
    private NotificationService notificationService;
    private OrganizationController controller;

    @BeforeEach
    void setUp() {
        organizationRepository = mock(OrganizationRepository.class);
        orgMembershipRepository = mock(OrgMembershipRepository.class);
        orgStaffRepository = mock(OrgStaffRepository.class);
        fileAssetRepository = mock(FileAssetRepository.class);
        planCatalog = mock(PlanCatalog.class);
        invitationService = mock(InvitationService.class);
        notificationService = mock(NotificationService.class);
        // A real OrganizationService (not a mock) so requireManagerMembership's
        // actual logic runs against the stubbed repository below -- it moved out
        // of this controller and into OrganizationService, shared with InvitationService.
        OrganizationService organizationService = new OrganizationService(organizationRepository, orgMembershipRepository, planCatalog);
        controller = new OrganizationController(organizationRepository, orgMembershipRepository,
                orgStaffRepository, fileAssetRepository, planCatalog, organizationService, invitationService,
                notificationService);
    }

    private static Organization org(String id, String name, String planName) {
        Organization o = new Organization();
        o.setId(id);
        o.setName(name);
        o.setPlanName(planName);
        o.setAdditionalSeats(0);
        return o;
    }

    private static OrgMembership membership(Organization org, Users user, boolean home, MembershipRole role) {
        OrgMembership m = new OrgMembership();
        m.setOrg(org);
        m.setUser(user);
        m.setHomeOrg(home);
        m.setRole(role);
        m.setStatus(MembershipStatus.ACTIVE);
        return m;
    }

    private static Users user(String id, String name, String email) {
        Users u = new Users();
        u.setId(id);
        u.setDisplayName(name);
        u.setEmail(email);
        return u;
    }

    /** Stubs the caller as an ACTIVE member of orgId with the given role --
     * what requireManagerMembership() looks up for every gated endpoint. */
    private void mockCallerMembership(Organization org, String callerId, MembershipRole role) {
        when(orgMembershipRepository.findByOrg_IdAndUser_Id(org.getId(), callerId))
                .thenReturn(Optional.of(membership(org, user(callerId, callerId, callerId + "@example.com"), false, role)));
        when(organizationRepository.findById(org.getId())).thenReturn(Optional.of(org));
    }

    @Test
    @SuppressWarnings("unchecked")
    void myMembershipsMapsIsHomePlanNameAndRole() {
        Organization acme = org("acme", "Acme Inc", "PRO");
        OrgMembership m = membership(acme, user("u1", "Ada", "ada@example.com"), true, MembershipRole.OWNER);
        when(orgMembershipRepository.findByUser_IdAndStatus("u1", MembershipStatus.ACTIVE)).thenReturn(List.of(m));
        when(orgMembershipRepository.countByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(1L);

        ResponseEntity<?> resp = controller.myMemberships("u1");

        List<Map<String, Object>> body = (List<Map<String, Object>>) resp.getBody();
        assertEquals(1, body.size());
        assertEquals("acme", body.get(0).get("id"));
        assertEquals(true, body.get(0).get("isHome"));
        assertEquals("PRO", body.get(0).get("planName"));
        assertEquals("OWNER", body.get(0).get("role"));
    }

    @Test
    void getOrganizationRejectsNonMember() {
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "outsider")).thenReturn(Optional.empty());

        ResponseEntity<?> resp = controller.getOrganization("outsider", "acme");

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
    }

    @Test
    void plainMemberIsRejectedFromEveryDetailEndpoint() {
        // "The organization should not be listed to the normal user" -- a plain
        // MEMBER is locked out of org details, members list, security settings,
        // and plan, not just the sensitive ones. Checked once here for
        // getOrganization; the others share the exact same requireManagerMembership().
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "member1", MembershipRole.MEMBER);

        ResponseEntity<?> resp = controller.getOrganization("member1", "acme");

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
    }

    @Test
    void adminCanViewOrganizationDetails() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "admin1", MembershipRole.ADMIN);
        when(orgMembershipRepository.countByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(1L);
        when(planCatalog.find("FREE")).thenReturn(Optional.of(
                new PlanDefinition("FREE", "Free", 150, true, Set.of(), 0, 0, 5, 2)));

        ResponseEntity<?> resp = controller.getOrganization("admin1", "acme");

        assertEquals(HttpStatus.OK, resp.getStatusCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void membersReturnsRawUppercaseRole() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "u1", MembershipRole.OWNER);
        OrgMembership m = membership(acme, user("u2", "Bob", "bob@example.com"), false, MembershipRole.MEMBER);
        when(orgMembershipRepository.findByOrg_IdAndStatus(eq("acme"), eq(MembershipStatus.ACTIVE), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(m)));

        ResponseEntity<?> resp = controller.members("u1", "acme", 0, 10);

        Page<Map<String, Object>> body = (Page<Map<String, Object>>) resp.getBody();
        assertEquals("MEMBER", body.getContent().get(0).get("role"));
        assertEquals("bob@example.com", body.getContent().get(0).get("email"));
    }

    @Test
    void membersRejectsAPlainMember() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "member1", MembershipRole.MEMBER);

        ResponseEntity<?> resp = controller.members("member1", "acme", 0, 10);

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void membersIsPagedTenAtATimeWithMoreFlaggedViaLast() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "u1", MembershipRole.OWNER);

        List<OrgMembership> allTwelve = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            allTwelve.add(membership(acme, user("u" + i, "User " + i, "u" + i + "@example.com"), false, MembershipRole.MEMBER));
        }

        when(orgMembershipRepository.findByOrg_IdAndStatus(eq("acme"), eq(MembershipStatus.ACTIVE), any(Pageable.class)))
                .thenAnswer(inv -> {
                    Pageable pageable = inv.getArgument(2);
                    int start = (int) pageable.getOffset();
                    int end = Math.min(start + pageable.getPageSize(), allTwelve.size());
                    return new PageImpl<>(allTwelve.subList(start, end), pageable, allTwelve.size());
                });

        Page<Map<String, Object>> firstPage = (Page<Map<String, Object>>) controller.members("u1", "acme", 0, 10).getBody();
        assertEquals(10, firstPage.getContent().size());
        assertFalse(firstPage.isLast());

        Page<Map<String, Object>> secondPage = (Page<Map<String, Object>>) controller.members("u1", "acme", 1, 10).getBody();
        assertEquals(2, secondPage.getContent().size());
        assertTrue(secondPage.isLast());
    }

    @Test
    void securitySettingsRoundTrip() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "u1", MembershipRole.OWNER);
        when(organizationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        OrganizationController.SecuritySettingsRequest request = new OrganizationController.SecuritySettingsRequest();
        request.setRequireSso(true);
        ResponseEntity<?> patchResp = controller.updateSecuritySettings("u1", "acme", request);

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) patchResp.getBody();
        assertEquals(true, body.get("requireSso"));
        assertEquals(true, body.get("allowExternalSharing")); // untouched fields keep their defaults
    }

    @Test
    void securitySettingsRejectsAPlainMember() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "member1", MembershipRole.MEMBER);

        ResponseEntity<?> resp = controller.getSecuritySettings("member1", "acme");

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
    }

    @Test
    void planComputesRealSeatsAndStorageWithPlaceholderPricing() {
        Organization acme = org("acme", "Acme Inc", "PRO");
        acme.setAdditionalSeats(2); // 2 extra seats purchased on top of PRO's plan default of 5
        mockCallerMembership(acme, "u1", MembershipRole.OWNER);
        when(planCatalog.find("PRO")).thenReturn(Optional.of(
                new PlanDefinition("PRO", "Pro", 600, false, Set.of("export-pptx"), 0, 0, 100, 5)));
        when(orgMembershipRepository.countByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(3L);
        OrgMembership m = membership(acme, user("u1", "Ada", "ada@example.com"), true, MembershipRole.OWNER);
        when(orgMembershipRepository.findByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(List.of(m));
        when(fileAssetRepository.sumSizeMbForOrg(eq("acme"), anyList())).thenReturn(2048.0);

        ResponseEntity<?> resp = controller.getPlan("u1", "acme");

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertEquals("PRO", body.get("planId"));
        assertEquals(3L, body.get("seatsUsed"));
        assertEquals(7, body.get("seatsTotal")); // plan default (5) + additional purchased (2)
        assertEquals(2.0, (double) body.get("storageUsedGb"), 0.001);
        assertEquals(100.0, body.get("storageTotalGb"));
        assertEquals("N/A", body.get("renewsOn"));
    }

    @Test
    void planRejectsAPlainMember() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "member1", MembershipRole.MEMBER);

        ResponseEntity<?> resp = controller.getPlan("member1", "acme");

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
    }

    @Test
    void getOrganizationSeatsTotalIsPlanDefaultPlusAdditionalSeats() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        acme.setAdditionalSeats(3);
        mockCallerMembership(acme, "u1", MembershipRole.OWNER);
        when(planCatalog.find("FREE")).thenReturn(Optional.of(
                new PlanDefinition("FREE", "Free", 150, true, Set.of(), 0, 0, 5, 2)));
        when(orgMembershipRepository.countByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(1L);

        ResponseEntity<?> resp = controller.getOrganization("u1", "acme");

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertEquals(5, body.get("seatsTotal")); // plan default (2) + additional purchased (3)
    }

    @Test
    void planStorageTotalGbIsRoundedToTwoDecimals() {
        Organization acme = org("acme", "Acme Inc", "PRO");
        mockCallerMembership(acme, "u1", MembershipRole.OWNER);
        when(planCatalog.find("PRO")).thenReturn(Optional.of(
                new PlanDefinition("PRO", "Pro", 600, false, Set.of(), 0, 0, 33.33333, 5)));
        when(orgMembershipRepository.countByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(1L);
        when(orgMembershipRepository.findByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(List.of());

        ResponseEntity<?> resp = controller.getPlan("u1", "acme");

        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertEquals(33.33, body.get("storageTotalGb"));
    }

    @Test
    void planTiersIdMatchesCode() {
        when(planCatalog.listAll()).thenReturn(List.of(
                new PlanDefinition("FREE", "Free", 150, true, Set.of(), 0, 0, 5, 2)));

        ResponseEntity<?> resp = controller.planTiers();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> body = (List<Map<String, Object>>) resp.getBody();
        assertEquals("FREE", body.get(0).get("id"));
    }

    // ---- member role management: OWNER-only -----------------------------

    @Test
    void ownerCanPromoteAMemberToAdmin() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "owner1", MembershipRole.OWNER);
        OrgMembership target = membership(acme, user("bob", "Bob", "bob@example.com"), false, MembershipRole.MEMBER);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "bob")).thenReturn(Optional.of(target));
        when(orgMembershipRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        OrganizationController.MemberRoleRequest request = new OrganizationController.MemberRoleRequest();
        request.setRole("ADMIN");
        ResponseEntity<?> resp = controller.updateMemberRole("owner1", "acme", "bob", request);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertEquals(MembershipRole.ADMIN, target.getRole());
    }

    @Test
    void adminCannotChangeAnyonesRole() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "admin1", MembershipRole.ADMIN);

        OrganizationController.MemberRoleRequest request = new OrganizationController.MemberRoleRequest();
        request.setRole("ADMIN");
        ResponseEntity<?> resp = controller.updateMemberRole("admin1", "acme", "bob", request);

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
        verify(orgMembershipRepository, never()).save(any());
    }

    @Test
    void plainMemberCannotChangeAnyonesRole() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "member1", MembershipRole.MEMBER);

        OrganizationController.MemberRoleRequest request = new OrganizationController.MemberRoleRequest();
        request.setRole("ADMIN");
        ResponseEntity<?> resp = controller.updateMemberRole("member1", "acme", "bob", request);

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
    }

    @Test
    void cannotChangeTheOwnersRole() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "owner1", MembershipRole.OWNER);
        OrgMembership ownerTarget = membership(acme, user("owner1", "Owner", "owner@example.com"), true, MembershipRole.OWNER);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "owner1")).thenReturn(Optional.of(ownerTarget));

        OrganizationController.MemberRoleRequest request = new OrganizationController.MemberRoleRequest();
        request.setRole("MEMBER");
        ResponseEntity<?> resp = controller.updateMemberRole("owner1", "acme", "owner1", request);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        verify(orgMembershipRepository, never()).save(any());
    }

    @Test
    void cannotGrantOwnershipThroughThisEndpoint() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        mockCallerMembership(acme, "owner1", MembershipRole.OWNER);

        OrganizationController.MemberRoleRequest request = new OrganizationController.MemberRoleRequest();
        request.setRole("OWNER");
        ResponseEntity<?> resp = controller.updateMemberRole("owner1", "acme", "bob", request);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        verify(orgMembershipRepository, never()).save(any());
    }

    // ---- invitations: thin delegation to InvitationService -----------------
    // InvitationService's own logic (code generation, race-safety, guards) is
    // covered in InvitationServiceTest; these just check the controller wires
    // requests/responses/errors through correctly.

    @Test
    void generateInviteCodeReturnsTheBase64EncodedCodeAllocationAndExpiry() {
        java.time.LocalDateTime expiresAt = java.time.LocalDateTime.now().plusHours(24);
        when(invitationService.generateCode("acme", "owner1", 3))
                .thenReturn(new InvitationService.GeneratedCode("4X8G2K", 3, expiresAt));

        OrganizationController.GenerateInviteCodeRequest request = new OrganizationController.GenerateInviteCodeRequest();
        request.setAllocation(3);
        ResponseEntity<?> resp = controller.generateInviteCode("owner1", "acme", request);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        String decoded = new String(java.util.Base64.getDecoder().decode((String) body.get("_c")), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals("4X8G2K", decoded);
        assertEquals(3, body.get("allocation"));
        assertEquals(expiresAt.toString(), body.get("expiresAt"));
    }

    @Test
    void generateInviteCodeMapsServiceErrorsToTheirStatus() {
        when(invitationService.generateCode("acme", "member1", 3))
                .thenThrow(new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "Requires organization admin or owner access"));

        OrganizationController.GenerateInviteCodeRequest request = new OrganizationController.GenerateInviteCodeRequest();
        request.setAllocation(3);
        ResponseEntity<?> resp = controller.generateInviteCode("member1", "acme", request);

        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void submitJoinCodeReturnsTheCreatedRequestDto() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        com.scisketch.render.modal.OrgJoinRequest joinRequest = new com.scisketch.render.modal.OrgJoinRequest();
        joinRequest.setId("req1");
        joinRequest.setOrg(acme);
        joinRequest.setRequestingUser(user("ada", "Ada Lovelace", "ada@example.com"));
        joinRequest.setStatus(com.scisketch.render.modal.JoinRequestStatus.PENDING);
        joinRequest.setCreatedAt(java.time.LocalDateTime.now());
        when(invitationService.submitCode("ada", "482913")).thenReturn(joinRequest);

        OrganizationController.JoinCodeRequest request = new OrganizationController.JoinCodeRequest();
        request.setCode("482913");
        ResponseEntity<?> resp = controller.submitJoinCode("ada", request);

        Map<String, Object> body = (Map<String, Object>) resp.getBody();
        assertEquals("req1", body.get("id"));
        assertEquals("acme", body.get("orgId"));
        assertEquals("PENDING", body.get("status"));
        assertEquals("Ada Lovelace", body.get("requestingUserName"));
    }

    @Test
    void decideJoinRequestRejectsAnInvalidDecisionValue() {
        OrganizationController.JoinRequestDecisionRequest request = new OrganizationController.JoinRequestDecisionRequest();
        request.setDecision("MAYBE");

        ResponseEntity<?> resp = controller.decideJoinRequest("owner1", "acme", "req1", request);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        verify(invitationService, never()).decide(any(), any(), any(), anyBoolean());
    }

    @Test
    void decideJoinRequestApprovePassesThroughAsTrue() {
        Organization acme = org("acme", "Acme Inc", "FREE");
        com.scisketch.render.modal.OrgJoinRequest joinRequest = new com.scisketch.render.modal.OrgJoinRequest();
        joinRequest.setId("req1");
        joinRequest.setOrg(acme);
        joinRequest.setRequestingUser(user("ada", "Ada Lovelace", "ada@example.com"));
        joinRequest.setStatus(com.scisketch.render.modal.JoinRequestStatus.APPROVED);
        joinRequest.setCreatedAt(java.time.LocalDateTime.now());
        when(invitationService.decide("acme", "req1", "owner1", true)).thenReturn(joinRequest);

        OrganizationController.JoinRequestDecisionRequest request = new OrganizationController.JoinRequestDecisionRequest();
        request.setDecision("approve");
        ResponseEntity<?> resp = controller.decideJoinRequest("owner1", "acme", "req1", request);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        verify(invitationService).decide("acme", "req1", "owner1", true);
    }
}
