package com.scisketch.render.service;

import com.scisketch.render.modal.MembershipRole;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for OrganizationService.createHomeOrgFor
 * -- every user gets exactly one home org, created at signup, and it must come
 * out shaped exactly as AccessControlService/EntitlementService/SecurityFilter
 * all assume: isHomeOrg=true, role=OWNER, status=ACTIVE.
 */
class OrganizationServiceTest {

    private OrganizationRepository organizationRepository;
    private OrgMembershipRepository orgMembershipRepository;
    private OrganizationService service;

    @BeforeEach
    void setUp() {
        organizationRepository = mock(OrganizationRepository.class);
        orgMembershipRepository = mock(OrgMembershipRepository.class);
        when(organizationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(orgMembershipRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new OrganizationService(organizationRepository, orgMembershipRepository, mock(PlanCatalog.class));
    }

    private static Users userWithName(String id, String displayName) {
        Users user = new Users();
        user.setId(id);
        user.setDisplayName(displayName);
        return user;
    }

    @Test
    void createHomeOrgNamesItAfterTheUser() {
        Users user = userWithName("u1", "Ada Lovelace");

        Organization org = service.createHomeOrgFor(user);

        assertEquals("Ada Lovelace's Workspace", org.getName());
        assertEquals("FREE", org.getPlanName());
    }

    @Test
    void createHomeOrgStartsWithNoAdditionalSeatsPurchased() {
        Users user = userWithName("u1", "Ada Lovelace");

        Organization org = service.createHomeOrgFor(user);

        // The org's effective seat total comes from the plan's defaultSeats at read
        // time (see OrganizationController.effectiveSeatsTotal) -- a brand new org
        // hasn't purchased anything extra yet.
        assertEquals(0, org.getAdditionalSeats());
    }

    @Test
    void createHomeOrgSetsUserAsActiveOrg() {
        Users user = userWithName("u1", "Ada Lovelace");

        Organization org = service.createHomeOrgFor(user);

        assertSame(org, user.getLastActiveOrg());
    }

    @Test
    void createHomeOrgMembershipIsHomeOwnerActive() {
        Users user = userWithName("u1", "Ada Lovelace");

        Organization org = service.createHomeOrgFor(user);

        ArgumentCaptor<OrgMembership> captor = ArgumentCaptor.forClass(OrgMembership.class);
        verify(orgMembershipRepository).save(captor.capture());
        OrgMembership membership = captor.getValue();

        assertTrue(membership.isHomeOrg());
        assertEquals(MembershipRole.OWNER, membership.getRole());
        assertEquals(MembershipStatus.ACTIVE, membership.getStatus());
        assertSame(user, membership.getUser());
        assertSame(org, membership.getOrg());
        assertNotNull(membership.getJoinedAt());
    }

    // ---- requireActiveMembership: any role, unlike requireManagerMembership ----

    @Test
    void requireActiveMembershipAcceptsAPlainMember() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership membership = new OrgMembership();
        membership.setOrg(acme);
        membership.setStatus(MembershipStatus.ACTIVE);
        membership.setRole(MembershipRole.MEMBER);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(membership));

        assertSame(membership, service.requireActiveMembership("member1", "acme"));
    }

    @Test
    void requireActiveMembershipRejectsANonMember() {
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "outsider")).thenReturn(java.util.Optional.empty());

        assertThrows(ResponseStatusException.class, () -> service.requireActiveMembership("outsider", "acme"));
    }

    // ---- searchActiveMembers: sanitization ------------------------------------

    private void stubSearchReturns(Page<OrgMembership> page) {
        when(orgMembershipRepository.searchActiveMembers(any(), any(), any(), any())).thenReturn(page);
    }

    private String capturedPattern() {
        ArgumentCaptor<String> patternCaptor = ArgumentCaptor.forClass(String.class);
        verify(orgMembershipRepository).searchActiveMembers(any(), any(), patternCaptor.capture(), any());
        return patternCaptor.getValue();
    }

    @Test
    void searchActiveMembersRequiresTheCallerToBeAMember() {
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "outsider")).thenReturn(java.util.Optional.empty());

        assertThrows(ResponseStatusException.class, () -> service.searchActiveMembers("acme", "outsider", "ada", 0, 10));
    }

    @Test
    void blankQueryBecomesANullPatternNotAWildcardEverything() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership caller = new OrgMembership();
        caller.setOrg(acme);
        caller.setStatus(MembershipStatus.ACTIVE);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(caller));
        stubSearchReturns(new PageImpl<>(java.util.List.of()));

        service.searchActiveMembers("acme", "member1", "   ", 0, 10);

        assertNull(capturedPattern());
    }

    @Test
    void percentAndUnderscoreInTheQueryAreEscapedNotTreatedAsWildcards() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership caller = new OrgMembership();
        caller.setOrg(acme);
        caller.setStatus(MembershipStatus.ACTIVE);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(caller));
        stubSearchReturns(new PageImpl<>(java.util.List.of()));

        // A real example: someone searching for an email containing a literal underscore.
        service.searchActiveMembers("acme", "member1", "john_doe%wild", 0, 10);

        assertEquals("%john\\_doe\\%wild%", capturedPattern());
    }

    @Test
    void aLiteralBackslashInTheQueryIsEscapedFirstSoItCantMaskLaterEscapes() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership caller = new OrgMembership();
        caller.setOrg(acme);
        caller.setStatus(MembershipStatus.ACTIVE);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(caller));
        stubSearchReturns(new PageImpl<>(java.util.List.of()));

        service.searchActiveMembers("acme", "member1", "a\\_b", 0, 10);

        assertEquals("%a\\\\\\_b%", capturedPattern());
    }

    @Test
    void queryIsLowercasedAndTrimmedBeforeMatching() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership caller = new OrgMembership();
        caller.setOrg(acme);
        caller.setStatus(MembershipStatus.ACTIVE);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(caller));
        stubSearchReturns(new PageImpl<>(java.util.List.of()));

        service.searchActiveMembers("acme", "member1", "  Ada LoveLace  ", 0, 10);

        assertEquals("%ada lovelace%", capturedPattern());
    }

    @Test
    void anExcessivelyLongQueryIsCappedRatherThanRejected() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership caller = new OrgMembership();
        caller.setOrg(acme);
        caller.setStatus(MembershipStatus.ACTIVE);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(caller));
        stubSearchReturns(new PageImpl<>(java.util.List.of()));

        String tooLong = "a".repeat(500);
        service.searchActiveMembers("acme", "member1", tooLong, 0, 10);

        String pattern = capturedPattern();
        // "%" + 100 a's + "%"
        assertEquals(102, pattern.length());
    }

    @Test
    void pageSizeIsClampedToAReasonableMaximum() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership caller = new OrgMembership();
        caller.setOrg(acme);
        caller.setStatus(MembershipStatus.ACTIVE);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(caller));
        stubSearchReturns(new PageImpl<>(java.util.List.of()));

        service.searchActiveMembers("acme", "member1", "ada", 0, 10_000);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(orgMembershipRepository).searchActiveMembers(any(), any(), any(), pageableCaptor.capture());
        assertEquals(25, pageableCaptor.getValue().getPageSize());
    }

    @Test
    void aNegativePageNumberIsClampedToZero() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership caller = new OrgMembership();
        caller.setOrg(acme);
        caller.setStatus(MembershipStatus.ACTIVE);
        when(orgMembershipRepository.findByOrg_IdAndUser_Id("acme", "member1")).thenReturn(java.util.Optional.of(caller));
        stubSearchReturns(new PageImpl<>(java.util.List.of()));

        service.searchActiveMembers("acme", "member1", "ada", -5, 10);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(orgMembershipRepository).searchActiveMembers(any(), any(), any(), pageableCaptor.capture());
        assertEquals(0, pageableCaptor.getValue().getPageNumber());
    }
}
