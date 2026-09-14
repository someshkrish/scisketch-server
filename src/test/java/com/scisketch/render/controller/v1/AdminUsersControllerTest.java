package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrgStaffRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.PlanCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for AdminUsersController's rework
 * onto org-scoped OrgStaff -- specifically the guards that changed shape:
 * cross-org promotion is now rejected outright (new), alongside the existing
 * self-demote and last-staff-member guards (preserved from the old
 * UserRole.ADMIN version, just re-scoped per org).
 */
class AdminUsersControllerTest {

    private UsersRepository usersRepository;
    private OrgMembershipRepository orgMembershipRepository;
    private OrgStaffRepository orgStaffRepository;
    private OrganizationRepository organizationRepository;
    private CurrentOrgResolver currentOrgResolver;
    private AdminUsersController controller;

    @BeforeEach
    void setUp() {
        usersRepository = mock(UsersRepository.class);
        orgMembershipRepository = mock(OrgMembershipRepository.class);
        orgStaffRepository = mock(OrgStaffRepository.class);
        organizationRepository = mock(OrganizationRepository.class);
        currentOrgResolver = mock(CurrentOrgResolver.class);
        PlanCatalog planCatalog = mock(PlanCatalog.class);

        controller = new AdminUsersController(usersRepository, orgMembershipRepository, orgStaffRepository,
                organizationRepository, planCatalog, currentOrgResolver);

        when(currentOrgResolver.resolve("caller")).thenReturn("acme");
    }

    private static Users user(String id) {
        Users u = new Users();
        u.setId(id);
        return u;
    }

    @Test
    void promotingANonMemberIsRejected() {
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "outsider", MembershipStatus.ACTIVE))
                .thenReturn(false);

        AdminUsersController.StaffRequest request = new AdminUsersController.StaffRequest();
        request.setStaff(true);

        ResponseEntity<?> resp = controller.updateStaff("caller", "outsider", request);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
    }

    @Test
    void promotingAnActiveMemberSucceeds() {
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "member", MembershipStatus.ACTIVE))
                .thenReturn(true);
        when(orgStaffRepository.existsByOrg_IdAndUser_Id("acme", "member")).thenReturn(false);
        when(usersRepository.findById("member")).thenReturn(Optional.of(user("member")));
        when(usersRepository.findById("caller")).thenReturn(Optional.of(user("caller")));
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(new Organization()));

        AdminUsersController.StaffRequest request = new AdminUsersController.StaffRequest();
        request.setStaff(true);

        ResponseEntity<?> resp = controller.updateStaff("caller", "member", request);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        verify(orgStaffRepository).save(any());
    }

    @Test
    void cannotSelfDemote() {
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "caller", MembershipStatus.ACTIVE))
                .thenReturn(true);
        when(orgStaffRepository.existsByOrg_IdAndUser_Id("acme", "caller")).thenReturn(true);

        AdminUsersController.StaffRequest request = new AdminUsersController.StaffRequest();
        request.setStaff(false);

        ResponseEntity<?> resp = controller.updateStaff("caller", "caller", request);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
    }

    @Test
    void cannotDemoteTheLastRemainingStaffMember() {
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "member", MembershipStatus.ACTIVE))
                .thenReturn(true);
        when(orgStaffRepository.existsByOrg_IdAndUser_Id("acme", "member")).thenReturn(true);
        when(orgStaffRepository.countByOrg_Id("acme")).thenReturn(1L);

        AdminUsersController.StaffRequest request = new AdminUsersController.StaffRequest();
        request.setStaff(false);

        ResponseEntity<?> resp = controller.updateStaff("caller", "member", request);

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        verify(orgStaffRepository, never()).delete(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void listScopesToCallersActiveOrgOnly() {
        Organization acme = new Organization();
        acme.setId("acme");
        OrgMembership m = new OrgMembership();
        m.setOrg(acme);
        m.setUser(user("member"));
        when(orgMembershipRepository.findByOrg_IdAndStatus("acme", MembershipStatus.ACTIVE)).thenReturn(List.of(m));

        ResponseEntity<?> resp = controller.list("caller");

        List<Map<String, Object>> body = (List<Map<String, Object>>) resp.getBody();
        assertEquals(1, body.size());
        assertEquals("member", body.get(0).get("id"));
    }
}
