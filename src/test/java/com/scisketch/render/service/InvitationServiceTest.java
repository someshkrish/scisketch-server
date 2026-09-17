package com.scisketch.render.service;

import com.scisketch.render.modal.JoinRequestStatus;
import com.scisketch.render.modal.MembershipRole;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.NotificationType;
import com.scisketch.render.modal.OrgInviteCode;
import com.scisketch.render.modal.OrgJoinRequest;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgInviteCodeRepository;
import com.scisketch.render.repository.OrgJoinRequestRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.UsersRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for InvitationService -- the
 * 6-digit org join-code flow. The code itself is low entropy, which is only
 * an acceptable tradeoff because it never grants membership on its own: it
 * files a request that a real OWNER/ADMIN decision must still approve. These
 * tests focus on that boundary and on the race-safety of deciding a request.
 */
class InvitationServiceTest {

    private OrgInviteCodeRepository orgInviteCodeRepository;
    private OrgJoinRequestRepository orgJoinRequestRepository;
    private OrgMembershipRepository orgMembershipRepository;
    private UsersRepository usersRepository;
    private OrganizationService organizationService;
    private NotificationService notificationService;
    private InvitationService invitationService;

    @BeforeEach
    void setUp() {
        orgInviteCodeRepository = mock(OrgInviteCodeRepository.class);
        orgJoinRequestRepository = mock(OrgJoinRequestRepository.class);
        orgMembershipRepository = mock(OrgMembershipRepository.class);
        usersRepository = mock(UsersRepository.class);
        organizationService = mock(OrganizationService.class);
        notificationService = mock(NotificationService.class);
        invitationService = new InvitationService(orgInviteCodeRepository, orgJoinRequestRepository,
                orgMembershipRepository, usersRepository, organizationService, notificationService);

        when(orgInviteCodeRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        // Mimics @PrePersist assigning an id on first save, same as the real entity.
        when(orgJoinRequestRepository.save(any())).thenAnswer(inv -> {
            OrgJoinRequest r = inv.getArgument(0);
            if (r.getId() == null) {
                r.setId("generated-request-id");
            }
            return r;
        });
    }

    private static Organization org(String id, String name) {
        Organization o = new Organization();
        o.setId(id);
        o.setName(name);
        return o;
    }

    private static Users user(String id, String name) {
        Users u = new Users();
        u.setId(id);
        u.setDisplayName(name);
        u.setEmail(id + "@example.com");
        return u;
    }

    private static OrgMembership membership(Organization org, Users user, MembershipRole role) {
        OrgMembership m = new OrgMembership();
        m.setOrg(org);
        m.setUser(user);
        m.setRole(role);
        m.setStatus(MembershipStatus.ACTIVE);
        return m;
    }

    // ---- generateCode ----------------------------------------------------

    @Test
    void generateCodeReturnsSixDigitsAndRevokesThePreviousOne() {
        Organization acme = org("acme", "Acme Inc");
        OrgMembership caller = membership(acme, user("owner1", "Owner"), MembershipRole.OWNER);
        when(organizationService.requireManagerMembership("owner1", "acme")).thenReturn(caller);
        when(organizationService.effectiveSeatsTotal(acme)).thenReturn(5);
        when(organizationService.seatsUsed("acme")).thenReturn(1L);
        OrgInviteCode previous = new OrgInviteCode();
        when(orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull("acme")).thenReturn(Optional.of(previous));

        InvitationService.GeneratedCode generated = invitationService.generateCode("acme", "owner1", 3);

        assertEquals(6, generated.rawCode().length());
        assertTrue(generated.rawCode().chars().allMatch(c -> Character.isUpperCase(c) || Character.isDigit(c)));
        assertEquals(3, generated.allocation());
        assertTrue(previous.getRevokedAt() != null, "previous active code should be revoked");
        verify(orgInviteCodeRepository).save(any(OrgInviteCode.class));
    }

    @Test
    void generateCodeRejectsAPlainMember() {
        when(organizationService.requireManagerMembership("member1", "acme"))
                .thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "Requires organization admin or owner access"));

        assertThrows(ResponseStatusException.class, () -> invitationService.generateCode("acme", "member1", 1));
    }

    @Test
    void generateCodeRejectsAnAllocationAboveAvailableSeats() {
        Organization acme = org("acme", "Acme Inc");
        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(acme, user("owner1", "Owner"), MembershipRole.OWNER));
        when(organizationService.effectiveSeatsTotal(acme)).thenReturn(5);
        when(organizationService.seatsUsed("acme")).thenReturn(3L); // 2 seats available

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> invitationService.generateCode("acme", "owner1", 3));
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(orgInviteCodeRepository, never()).save(any());
    }

    @Test
    void generateCodeRejectsWhenNoSeatsAreAvailableAtAll() {
        Organization acme = org("acme", "Acme Inc");
        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(acme, user("owner1", "Owner"), MembershipRole.OWNER));
        when(organizationService.effectiveSeatsTotal(acme)).thenReturn(2);
        when(organizationService.seatsUsed("acme")).thenReturn(2L);

        assertThrows(ResponseStatusException.class, () -> invitationService.generateCode("acme", "owner1", 1));
        verify(orgInviteCodeRepository, never()).save(any());
    }

    @Test
    void generateCodeRejectsANullOrNonPositiveAllocation() {
        Organization acme = org("acme", "Acme Inc");
        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(acme, user("owner1", "Owner"), MembershipRole.OWNER));
        when(organizationService.effectiveSeatsTotal(acme)).thenReturn(5);
        when(organizationService.seatsUsed("acme")).thenReturn(0L);

        assertThrows(ResponseStatusException.class, () -> invitationService.generateCode("acme", "owner1", null));
        assertThrows(ResponseStatusException.class, () -> invitationService.generateCode("acme", "owner1", 0));
    }

    // ---- getActiveCodeStatus -------------------------------------------------

    @Test
    void activeCodeStatusReflectsTheCurrentCodeWithoutTheRawDigits() {
        OrgInviteCode code = new OrgInviteCode();
        code.setId("code1");
        code.setAllocation(3);
        code.setExpiresAt(java.time.LocalDateTime.now().plusHours(1));
        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(org("acme", "Acme Inc"), user("owner1", "Owner"), MembershipRole.OWNER));
        when(orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull("acme")).thenReturn(Optional.of(code));
        when(orgJoinRequestRepository.countByInviteCode_IdAndStatus("code1", JoinRequestStatus.PENDING)).thenReturn(1L);
        when(orgJoinRequestRepository.countActiveApprovedRedemptions("code1")).thenReturn(0L);

        InvitationService.ActiveCodeStatus status = invitationService.getActiveCodeStatus("acme", "owner1");

        assertTrue(status.active());
        assertEquals(3, status.allocation());
        assertEquals(1L, status.redeemed());
    }

    @Test
    void activeCodeStatusIsInactiveWithNoLiveCode() {
        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(org("acme", "Acme Inc"), user("owner1", "Owner"), MembershipRole.OWNER));
        when(orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull("acme")).thenReturn(Optional.empty());

        assertFalse(invitationService.getActiveCodeStatus("acme", "owner1").active());
    }

    // ---- submitCode --------------------------------------------------------

    @Test
    void submitCodeCreatesAPendingRequestAndNotifiesEveryManager() {
        Organization acme = org("acme", "Acme Inc");
        Users owner = user("owner1", "Owner");
        Users admin = user("admin1", "Admin");
        Users requester = user("ada", "Ada Lovelace");

        OrgInviteCode code = new OrgInviteCode();
        code.setId("code1");
        code.setOrg(acme);
        code.setAllocation(5);
        when(orgInviteCodeRepository.findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(anyString(), any()))
                .thenReturn(Optional.of(code));
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "ada")).thenReturn(Optional.empty());
        when(orgJoinRequestRepository.existsByOrg_IdAndRequestingUser_IdAndStatus("acme", "ada", JoinRequestStatus.PENDING))
                .thenReturn(false);
        when(usersRepository.getReferenceById("ada")).thenReturn(requester);
        when(orgMembershipRepository.findByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(List.of(
                membership(acme, owner, MembershipRole.OWNER),
                membership(acme, admin, MembershipRole.ADMIN)));

        OrgJoinRequest request = invitationService.submitCode("ada", "482913");

        assertEquals(JoinRequestStatus.PENDING, request.getStatus());
        verify(notificationService).create(eq(owner), eq(NotificationType.ORG_JOIN_REQUEST), anyMap(), eq(acme), eq("JOIN_REQUEST"), anyString());
        verify(notificationService).create(eq(admin), eq(NotificationType.ORG_JOIN_REQUEST), anyMap(), eq(acme), eq("JOIN_REQUEST"), anyString());
    }

    @Test
    void submitCodeRejectsAnInvalidOrExpiredCode() {
        when(orgInviteCodeRepository.findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(anyString(), any()))
                .thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> invitationService.submitCode("ada", "000000"));
        assertEquals(org.springframework.http.HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void submitCodeRejectsSomeoneAlreadyAMember() {
        Organization acme = org("acme", "Acme Inc");
        OrgInviteCode code = new OrgInviteCode();
        code.setOrg(acme);
        when(orgInviteCodeRepository.findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(anyString(), any()))
                .thenReturn(Optional.of(code));
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "ada"))
                .thenReturn(Optional.of(membership(acme, user("ada", "Ada"), MembershipRole.MEMBER)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> invitationService.submitCode("ada", "482913"));
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(orgJoinRequestRepository, never()).save(any());
    }

    @Test
    void submitCodeRejectsADuplicatePendingRequest() {
        Organization acme = org("acme", "Acme Inc");
        OrgInviteCode code = new OrgInviteCode();
        code.setOrg(acme);
        when(orgInviteCodeRepository.findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(anyString(), any()))
                .thenReturn(Optional.of(code));
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "ada")).thenReturn(Optional.empty());
        when(orgJoinRequestRepository.existsByOrg_IdAndRequestingUser_IdAndStatus("acme", "ada", JoinRequestStatus.PENDING))
                .thenReturn(true);

        assertThrows(ResponseStatusException.class, () -> invitationService.submitCode("ada", "482913"));
        verify(orgJoinRequestRepository, never()).save(any());
    }

    @Test
    void submitCodeRejectsABlankCode() {
        assertThrows(ResponseStatusException.class, () -> invitationService.submitCode("ada", "  "));
    }

    // ---- decide --------------------------------------------------------------

    @Test
    void approvingCreatesAnActiveMembershipAndResolvesEveryFannedOutNotification() {
        Organization acme = org("acme", "Acme Inc");
        Users requester = user("ada", "Ada Lovelace");
        Users owner = user("owner1", "Owner");
        OrgJoinRequest request = new OrgJoinRequest();
        request.setId("req1");
        request.setOrg(acme);
        request.setRequestingUser(requester);
        request.setStatus(JoinRequestStatus.PENDING);

        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(acme, owner, MembershipRole.OWNER));
        when(organizationService.effectiveSeatsTotal(acme)).thenReturn(5);
        when(organizationService.seatsUsed("acme")).thenReturn(1L);
        when(orgJoinRequestRepository.findByIdAndOrg_Id("req1", "acme")).thenReturn(Optional.of(request));
        when(usersRepository.getReferenceById("owner1")).thenReturn(owner);
        when(orgJoinRequestRepository.decideIfPending(eq("req1"), eq(JoinRequestStatus.APPROVED), eq(owner), any()))
                .thenReturn(1);

        OrgJoinRequest result = invitationService.decide("acme", "req1", "owner1", true);

        // decideIfPending is a raw JPQL bulk UPDATE -- it never touches this managed entity, so
        // the returned object must be updated in-memory too, or callers (and the HTTP response
        // built from it) would see a stale PENDING status despite the decision having succeeded.
        assertEquals(JoinRequestStatus.APPROVED, result.getStatus());
        assertEquals(owner, result.getDecidedBy());
        verify(orgMembershipRepository).save(argThatMembershipIsActiveMemberFor(requester, acme));
        verify(notificationService).resolveByRelatedEntity("JOIN_REQUEST", "req1");
        verify(notificationService).create(eq(requester), eq(NotificationType.ORG_JOIN_APPROVED), anyMap(), eq(acme), eq("JOIN_REQUEST"), eq("req1"));
    }

    @Test
    void rejectingNeverCreatesAMembership() {
        Organization acme = org("acme", "Acme Inc");
        Users requester = user("ada", "Ada Lovelace");
        Users owner = user("owner1", "Owner");
        OrgJoinRequest request = new OrgJoinRequest();
        request.setId("req1");
        request.setOrg(acme);
        request.setRequestingUser(requester);
        request.setStatus(JoinRequestStatus.PENDING);

        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(acme, owner, MembershipRole.OWNER));
        when(orgJoinRequestRepository.findByIdAndOrg_Id("req1", "acme")).thenReturn(Optional.of(request));
        when(usersRepository.getReferenceById("owner1")).thenReturn(owner);
        when(orgJoinRequestRepository.decideIfPending(eq("req1"), eq(JoinRequestStatus.REJECTED), eq(owner), any()))
                .thenReturn(1);

        OrgJoinRequest result = invitationService.decide("acme", "req1", "owner1", false);

        assertEquals(JoinRequestStatus.REJECTED, result.getStatus());
        verify(orgMembershipRepository, never()).save(any());
        verify(notificationService).create(eq(requester), eq(NotificationType.ORG_JOIN_REJECTED), anyMap(), eq(acme), eq("JOIN_REQUEST"), eq("req1"));
    }

    @Test
    void decidingAnAlreadyDecidedRequestIsRejectedWithConflict() {
        Organization acme = org("acme", "Acme Inc");
        Users owner = user("owner1", "Owner");
        OrgJoinRequest request = new OrgJoinRequest();
        request.setOrg(acme);
        request.setRequestingUser(user("ada", "Ada"));
        request.setStatus(JoinRequestStatus.PENDING);

        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(acme, owner, MembershipRole.OWNER));
        when(organizationService.effectiveSeatsTotal(acme)).thenReturn(5);
        when(organizationService.seatsUsed("acme")).thenReturn(1L);
        when(orgJoinRequestRepository.findByIdAndOrg_Id("req1", "acme")).thenReturn(Optional.of(request));
        when(usersRepository.getReferenceById("owner1")).thenReturn(owner);
        // Someone else's decision already won the race -- 0 rows affected.
        when(orgJoinRequestRepository.decideIfPending(eq("req1"), any(), eq(owner), any())).thenReturn(0);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> invitationService.decide("acme", "req1", "owner1", true));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, ex.getStatusCode());
        verify(orgMembershipRepository, never()).save(any());
    }

    @Test
    void approvingIsRejectedWhenTheOrgHasNoSeatsLeft() {
        Organization acme = org("acme", "Acme Inc");
        Users owner = user("owner1", "Owner");
        OrgJoinRequest request = new OrgJoinRequest();
        request.setId("req1");
        request.setOrg(acme);
        request.setRequestingUser(user("ada", "Ada"));
        request.setStatus(JoinRequestStatus.PENDING);

        when(organizationService.requireManagerMembership("owner1", "acme"))
                .thenReturn(membership(acme, owner, MembershipRole.OWNER));
        when(organizationService.effectiveSeatsTotal(acme)).thenReturn(2);
        when(organizationService.seatsUsed("acme")).thenReturn(2L); // already full
        when(orgJoinRequestRepository.findByIdAndOrg_Id("req1", "acme")).thenReturn(Optional.of(request));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> invitationService.decide("acme", "req1", "owner1", true));
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(orgJoinRequestRepository, never()).decideIfPending(any(), any(), any(), any());
        verify(orgMembershipRepository, never()).save(any());
    }

    // ---- submitCode: allocation caps redemptions ----------------------------

    @Test
    void submitCodeRejectsOnceAllocationIsFullyRedeemed() {
        Organization acme = org("acme", "Acme Inc");
        OrgInviteCode code = new OrgInviteCode();
        code.setId("code1");
        code.setOrg(acme);
        code.setAllocation(2);
        when(orgInviteCodeRepository.findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(anyString(), any()))
                .thenReturn(Optional.of(code));
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "ada")).thenReturn(Optional.empty());
        when(orgJoinRequestRepository.existsByOrg_IdAndRequestingUser_IdAndStatus("acme", "ada", JoinRequestStatus.PENDING))
                .thenReturn(false);
        // One already pending, one already approved -- allocation of 2 is spent.
        when(orgJoinRequestRepository.countByInviteCode_IdAndStatus("code1", JoinRequestStatus.PENDING)).thenReturn(1L);
        when(orgJoinRequestRepository.countActiveApprovedRedemptions("code1")).thenReturn(1L);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> invitationService.submitCode("ada", "482913"));
        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(orgJoinRequestRepository, never()).save(any());
    }

    /** The bug this guards against: an OWNER removes the member who redeemed the
     * code's one and only seat, expecting it to free back up -- if the seat-limit
     * check still read the raw (permanent) APPROVED status count instead of
     * countActiveApprovedRedemptions, this would incorrectly still reject. */
    @Test
    void submitCodeAllowsRedeemingAgainOnceARemovedMembersSeatIsFreed() {
        Organization acme = org("acme", "Acme Inc");
        Users requester = user("bob", "Bob");
        OrgInviteCode code = new OrgInviteCode();
        code.setId("code1");
        code.setOrg(acme);
        code.setAllocation(1);
        when(orgInviteCodeRepository.findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(anyString(), any()))
                .thenReturn(Optional.of(code));
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "bob")).thenReturn(Optional.empty());
        when(orgJoinRequestRepository.existsByOrg_IdAndRequestingUser_IdAndStatus("acme", "bob", JoinRequestStatus.PENDING))
                .thenReturn(false);
        when(usersRepository.getReferenceById("bob")).thenReturn(requester);
        // The original redeemer's request is still APPROVED forever, but they were removed --
        // countActiveApprovedRedemptions reports 0, not 1, so the seat is available again.
        when(orgJoinRequestRepository.countByInviteCode_IdAndStatus("code1", JoinRequestStatus.PENDING)).thenReturn(0L);
        when(orgJoinRequestRepository.countActiveApprovedRedemptions("code1")).thenReturn(0L);
        when(orgMembershipRepository.findByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(List.of());

        OrgJoinRequest request = invitationService.submitCode("bob", "482913");

        assertEquals(JoinRequestStatus.PENDING, request.getStatus());
        verify(orgJoinRequestRepository).save(any());
    }

    // ---- reservedSeats: what the License page shows in the "reserved" shade -

    @Test
    void reservedSeatsIsTheActiveCodesAllocationMinusItsApprovedRedemptions() {
        OrgInviteCode code = new OrgInviteCode();
        code.setId("code1");
        code.setAllocation(5);
        when(orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull("acme")).thenReturn(Optional.of(code));
        code.setExpiresAt(java.time.LocalDateTime.now().plusHours(1));
        when(orgJoinRequestRepository.countActiveApprovedRedemptions("code1")).thenReturn(2L);

        assertEquals(3, invitationService.reservedSeats("acme"));
    }

    /** Same bug as submitCodeAllowsRedeemingAgainOnceARemovedMembersSeatIsFreed, seen from the
     * License page's "reserved" figure instead of the join-code redemption path. */
    @Test
    void reservedSeatsReleasesASeatOnceItsRedeemingMemberIsRemoved() {
        OrgInviteCode code = new OrgInviteCode();
        code.setId("code1");
        code.setAllocation(1);
        code.setExpiresAt(java.time.LocalDateTime.now().plusHours(1));
        when(orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull("acme")).thenReturn(Optional.of(code));
        when(orgJoinRequestRepository.countActiveApprovedRedemptions("code1")).thenReturn(0L);

        assertEquals(1, invitationService.reservedSeats("acme"));
    }

    @Test
    void reservedSeatsIsZeroWithNoActiveCode() {
        when(orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull("acme")).thenReturn(Optional.empty());

        assertEquals(0, invitationService.reservedSeats("acme"));
    }

    @Test
    void reservedSeatsIsZeroOnceTheActiveCodeHasExpired() {
        OrgInviteCode code = new OrgInviteCode();
        code.setId("code1");
        code.setAllocation(5);
        code.setExpiresAt(java.time.LocalDateTime.now().minusMinutes(1));
        when(orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull("acme")).thenReturn(Optional.of(code));

        assertEquals(0, invitationService.reservedSeats("acme"));
    }

    private static OrgMembership argThatMembershipIsActiveMemberFor(Users expectedUser, Organization expectedOrg) {
        return org.mockito.ArgumentMatchers.argThat(m ->
                m != null && m.getUser() == expectedUser && m.getOrg() == expectedOrg
                        && m.getStatus() == MembershipStatus.ACTIVE && m.getRole() == MembershipRole.MEMBER);
    }
}
