package com.scisketch.render.access;

import com.scisketch.render.modal.Folder;
import com.scisketch.render.modal.FolderShare;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.ResourceShareLink;
import com.scisketch.render.modal.SharePermission;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.SketchShare;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.FolderRepository;
import com.scisketch.render.repository.FolderShareRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.OrganizationRepository;
import com.scisketch.render.repository.ResourceShareLinkRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.repository.SketchShareRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;
import org.springframework.data.domain.Page;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (Mockito, no Spring context) for AccessControlService -- the
 * highest-risk, most logic-dense part of the sharing design. Covers: basic
 * resolution (owner/direct share/org share), the "highest grant wins" folder
 * inheritance rule, the permission ceiling on grants, and cascading
 * revocation/downgrade including the early-stop pruning and the
 * through-an-already-revoked-node case.
 */
class AccessControlServiceTest {

    private FolderRepository folderRepository;
    private SketchRepository sketchRepository;
    private FolderShareRepository folderShareRepository;
    private SketchShareRepository sketchShareRepository;
    private OrgMembershipRepository orgMembershipRepository;
    private OrganizationRepository organizationRepository;
    private UsersRepository usersRepository;
    private CurrentOrgResolver currentOrgResolver;
    private ResourceShareLinkRepository resourceShareLinkRepository;
    private AccessControlService service;

    @BeforeEach
    void setUp() {
        folderRepository = mock(FolderRepository.class);
        sketchRepository = mock(SketchRepository.class);
        folderShareRepository = mock(FolderShareRepository.class);
        sketchShareRepository = mock(SketchShareRepository.class);
        orgMembershipRepository = mock(OrgMembershipRepository.class);
        organizationRepository = mock(OrganizationRepository.class);
        usersRepository = mock(UsersRepository.class);
        // Unstubbed -- resolve() returns null by default, so assertSharingAllowed's
        // "no active org to enforce policy against" fail-open path applies unless a
        // test explicitly stubs it. Keeps every pre-existing grant test below passing
        // unchanged even though they predate the external-sharing policy check.
        currentOrgResolver = mock(CurrentOrgResolver.class);
        resourceShareLinkRepository = mock(ResourceShareLinkRepository.class);
        service = new AccessControlService(folderRepository, sketchRepository, folderShareRepository,
                sketchShareRepository, orgMembershipRepository, organizationRepository, usersRepository, currentOrgResolver,
                resourceShareLinkRepository);

        when(folderShareRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(sketchShareRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(resourceShareLinkRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static Users user(String id) {
        Users u = new Users();
        u.setId(id);
        return u;
    }

    private static Organization org(String id) {
        Organization o = new Organization();
        o.setId(id);
        return o;
    }

    private static Folder folder(String id, Users owner, Folder parent) {
        Folder f = new Folder();
        f.setId(id);
        f.setOwner(owner);
        f.setParentFolder(parent);
        return f;
    }

    private static Sketch sketch(String id, Users owner, Folder folder) {
        Sketch s = new Sketch();
        s.setId(id);
        s.setOwner(owner);
        s.setFolder(folder);
        return s;
    }

    private static FolderShare folderShare(String id, Folder folder, Users sharedWithUser, Organization sharedWithOrg,
            SharePermission permission, FolderShare derivedFrom) {
        FolderShare share = new FolderShare();
        share.setId(id);
        share.setFolder(folder);
        share.setSharedWithUser(sharedWithUser);
        share.setSharedWithOrg(sharedWithOrg);
        share.setPermission(permission);
        share.setDerivedFromShare(derivedFrom);
        return share;
    }

    // ---- resolveFolderAccess: basics ---------------------------------------

    @Test
    void ownerAlwaysHasEditAccess() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));

        assertEquals(AccessLevel.EDIT, service.resolveFolderAccess("f1", "owner"));
    }

    @Test
    void strangerWithNoShareHasNoAccess() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1")).thenReturn(List.of());

        assertEquals(AccessLevel.NONE, service.resolveFolderAccess("f1", "stranger"));
    }

    @Test
    void directUserShareGrantsItsPermission() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1"))
                .thenReturn(List.of(folderShare("s1", f, user("bob"), null, SharePermission.VIEW, null)));

        assertEquals(AccessLevel.VIEW, service.resolveFolderAccess("f1", "bob"));
    }

    @Test
    void orgShareGrantsAccessOnlyToActiveMembers() {
        Organization acme = org("acme");
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1"))
                .thenReturn(List.of(folderShare("s1", f, null, acme, SharePermission.EDIT, null)));
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "carol", MembershipStatus.ACTIVE))
                .thenReturn(true);
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "dave", MembershipStatus.ACTIVE))
                .thenReturn(false);

        assertEquals(AccessLevel.EDIT, service.resolveFolderAccess("f1", "carol"));
        assertEquals(AccessLevel.NONE, service.resolveFolderAccess("f1", "dave"));
    }

    // ---- folder inheritance: highest grant wins, not closest ---------------

    @Test
    void grandparentGrantIsInheritedByChildFolder() {
        Folder grandparent = folder("gp", user("owner"), null);
        Folder parent = folder("p", user("owner"), grandparent);
        Folder child = folder("c", user("owner"), parent);
        when(folderRepository.findById("c")).thenReturn(Optional.of(child));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("c")).thenReturn(List.of());
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("p")).thenReturn(List.of());
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("gp"))
                .thenReturn(List.of(folderShare("s1", grandparent, user("bob"), null, SharePermission.VIEW, null)));

        assertEquals(AccessLevel.VIEW, service.resolveFolderAccess("c", "bob"));
    }

    @Test
    void higherAncestorGrantWinsOverLowerCloserOne() {
        // Grandparent shares EDIT, the closer parent only shares VIEW, to the same
        // user -- effective access must be EDIT: a broader share only adds access,
        // it never lets a narrower closer one cap what an ancestor already granted.
        Folder grandparent = folder("gp", user("owner"), null);
        Folder parent = folder("p", user("owner"), grandparent);
        when(folderRepository.findById("p")).thenReturn(Optional.of(parent));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("p"))
                .thenReturn(List.of(folderShare("s-close", parent, user("bob"), null, SharePermission.VIEW, null)));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("gp"))
                .thenReturn(List.of(folderShare("s-far", grandparent, user("bob"), null, SharePermission.EDIT, null)));

        assertEquals(AccessLevel.EDIT, service.resolveFolderAccess("p", "bob"));
    }

    // ---- resolveSketchAccess ------------------------------------------------

    @Test
    void sketchInheritsAccessFromItsFolder() {
        Folder f = folder("f1", user("owner"), null);
        Sketch s = sketch("sk1", user("owner"), f);
        when(sketchRepository.findById("sk1")).thenReturn(Optional.of(s));
        when(sketchShareRepository.findBySketch_IdAndRevokedAtIsNull("sk1")).thenReturn(List.of());
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1"))
                .thenReturn(List.of(folderShare("s1", f, user("bob"), null, SharePermission.EDIT, null)));

        assertEquals(AccessLevel.EDIT, service.resolveSketchAccess("sk1", "bob"));
    }

    // ---- requireAccess: the controller-facing choke point ------------------

    @Test
    void requireAccessThrowsNotFoundForMissingResource() {
        when(folderRepository.existsById("missing")).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.requireAccess(ResourceType.FOLDER, "missing", "bob", AccessLevel.VIEW));
        assertEquals(404, ex.getStatusCode().value());
    }

    @Test
    void requireAccessThrowsForbiddenWhenBelowMinLevel() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.existsById("f1")).thenReturn(true);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1"))
                .thenReturn(List.of(folderShare("s1", f, user("bob"), null, SharePermission.VIEW, null)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.requireAccess(ResourceType.FOLDER, "f1", "bob", AccessLevel.EDIT));
        assertEquals(403, ex.getStatusCode().value());
    }

    // ---- the permission ceiling ---------------------------------------------

    @Test
    void ownerCanGrantEditWithNoLineage() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));

        FolderShare share = service.grantFolderAccess("f1", "owner", "bob", null, SharePermission.EDIT);

        assertEquals(SharePermission.EDIT, share.getPermission());
        assertNull(share.getDerivedFromShare());
    }

    @Test
    void viewHolderCannotGrantEdit() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1"))
                .thenReturn(List.of(folderShare("s1", f, user("bob"), null, SharePermission.VIEW, null)));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.grantFolderAccess("f1", "bob", "carol", null, SharePermission.EDIT));
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void viewHolderCanReshareAtViewLevelWithLineageRecorded() {
        Folder f = folder("f1", user("owner"), null);
        FolderShare originalGrant = folderShare("s1", f, user("bob"), null, SharePermission.VIEW, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1")).thenReturn(List.of(originalGrant));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));
        when(usersRepository.findById("carol")).thenReturn(Optional.of(user("carol")));

        FolderShare reshare = service.grantFolderAccess("f1", "bob", "carol", null, SharePermission.VIEW);

        assertEquals(SharePermission.VIEW, reshare.getPermission());
        assertNotNull(reshare.getDerivedFromShare());
        assertEquals("s1", reshare.getDerivedFromShare().getId());
    }

    @Test
    void editHolderCanGrantEditToSomeoneElse() {
        Folder f = folder("f1", user("owner"), null);
        FolderShare originalGrant = folderShare("s1", f, user("bob"), null, SharePermission.EDIT, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1")).thenReturn(List.of(originalGrant));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));
        when(usersRepository.findById("carol")).thenReturn(Optional.of(user("carol")));

        FolderShare reshare = service.grantFolderAccess("f1", "bob", "carol", null, SharePermission.EDIT);

        assertEquals(SharePermission.EDIT, reshare.getPermission());
    }

    // ---- cascading revocation -----------------------------------------------

    @Test
    void revokeRejectsAUserWithNoAccessToTheResource() {
        // Surfaced by an end-to-end check, not a unit test: revoke/downgrade had no
        // authorization check at all until this fix -- any authenticated stranger
        // could revoke an arbitrary shareId with zero relationship to the resource.
        Folder f = folder("f1", user("owner"), null);
        FolderShare share = folderShare("s1", f, user("bob"), null, SharePermission.EDIT, null);
        when(folderShareRepository.findById("s1")).thenReturn(Optional.of(share));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1")).thenReturn(List.of(share));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.revokeFolderShare("s1", "stranger", false));
        assertEquals(403, ex.getStatusCode().value());
        assertNull(share.getRevokedAt());
    }

    @Test
    void revokeIsAllowedForAnEditHolderWhoIsNotTheOwner() {
        Folder f = folder("f1", user("owner"), null);
        FolderShare editorGrant = folderShare("editor-grant", f, user("editor"), null, SharePermission.EDIT, null);
        FolderShare targetShare = folderShare("s1", f, user("bob"), null, SharePermission.VIEW, null);
        when(folderShareRepository.findById("s1")).thenReturn(Optional.of(targetShare));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1")).thenReturn(List.of(editorGrant, targetShare));
        when(usersRepository.findById("editor")).thenReturn(Optional.of(user("editor")));

        service.revokeFolderShare("s1", "editor", false);

        assertNotNull(targetShare.getRevokedAt());
    }

    @Test
    void defaultRevokeDoesNotTouchDerivedShares() {
        FolderShare parentShare = folderShare("parent", folder("f1", user("owner"), null), user("bob"), null,
                SharePermission.EDIT, null);
        when(folderShareRepository.findById("parent")).thenReturn(Optional.of(parentShare));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(user("owner")));

        service.revokeFolderShare("parent", "owner", false);

        assertNotNull(parentShare.getRevokedAt());
        verify(folderShareRepository, never()).findByDerivedFromShare_Id(anyString());
    }

    @Test
    void cascadeRevokeReachesDescendants() {
        Folder f = folder("f1", user("owner"), null);
        FolderShare parentShare = folderShare("parent", f, user("bob"), null, SharePermission.EDIT, null);
        FolderShare childShare = folderShare("child", f, user("carol"), null, SharePermission.EDIT, parentShare);
        when(folderShareRepository.findById("parent")).thenReturn(Optional.of(parentShare));
        when(folderShareRepository.findByDerivedFromShare_Id("parent")).thenReturn(List.of(childShare));
        when(folderShareRepository.findByDerivedFromShare_Id("child")).thenReturn(List.of());
        when(usersRepository.findById("owner")).thenReturn(Optional.of(user("owner")));

        service.revokeFolderShare("parent", "owner", true);

        assertNotNull(parentShare.getRevokedAt());
        assertNotNull(childShare.getRevokedAt());
    }

    @Test
    void cascadeRevokeReachesThroughAnAlreadyRevokedIntermediateNode() {
        // parent -> child (already revoked, independently, earlier) -> grandchild
        // (still active). Cascading a revoke from parent must still reach
        // grandchild by walking through child's lineage pointer, even though
        // child itself is already revoked.
        Folder f = folder("f1", user("owner"), null);
        FolderShare parentShare = folderShare("parent", f, user("bob"), null, SharePermission.EDIT, null);
        FolderShare childShare = folderShare("child", f, user("carol"), null, SharePermission.EDIT, parentShare);
        childShare.setRevokedAt(LocalDateTime.now().minusDays(1));
        FolderShare grandchildShare = folderShare("grandchild", f, user("dave"), null, SharePermission.EDIT, childShare);

        when(folderShareRepository.findById("parent")).thenReturn(Optional.of(parentShare));
        when(folderShareRepository.findByDerivedFromShare_Id("parent")).thenReturn(List.of(childShare));
        when(folderShareRepository.findByDerivedFromShare_Id("child")).thenReturn(List.of(grandchildShare));
        when(folderShareRepository.findByDerivedFromShare_Id("grandchild")).thenReturn(List.of());
        when(usersRepository.findById("owner")).thenReturn(Optional.of(user("owner")));

        service.revokeFolderShare("parent", "owner", true);

        assertNotNull(grandchildShare.getRevokedAt());
    }

    @Test
    void cascadeDowngradeStopsEarlyOnAnAlreadyCompliantSubtree() {
        // parent EDIT -> child VIEW (already <= the new bound). Downgrading parent
        // to VIEW must not even query child's own descendants, since the ceiling
        // invariant guarantees they're already compliant too.
        Folder f = folder("f1", user("owner"), null);
        FolderShare parentShare = folderShare("parent", f, user("bob"), null, SharePermission.EDIT, null);
        FolderShare childShare = folderShare("child", f, user("carol"), null, SharePermission.VIEW, parentShare);

        when(folderShareRepository.findById("parent")).thenReturn(Optional.of(parentShare));
        when(folderShareRepository.findByDerivedFromShare_Id("parent")).thenReturn(List.of(childShare));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(user("owner")));

        service.downgradeFolderShare("parent", SharePermission.VIEW, "owner", true);

        assertEquals(SharePermission.VIEW, parentShare.getPermission());
        assertEquals(SharePermission.VIEW, childShare.getPermission());
        verify(folderShareRepository, never()).findByDerivedFromShare_Id("child");
    }

    @Test
    void downgradeCannotBeUsedToRaiseAPermission() {
        FolderShare share = folderShare("s1", folder("f1", user("owner"), null), user("bob"), null,
                SharePermission.VIEW, null);
        when(folderShareRepository.findById("s1")).thenReturn(Optional.of(share));

        assertThrows(ResponseStatusException.class,
                () -> service.downgradeFolderShare("s1", SharePermission.EDIT, "owner", false));
    }

    // ---- allowExternalSharing enforcement (DOCUMENTATION.md §11's deferred gap) --

    @Test
    void grantingToAnActiveMemberOfTheGrantersOwnOrgIsNeverBlocked() {
        // Not "external" at all -- must succeed regardless of allowExternalSharing.
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));
        when(currentOrgResolver.resolve("owner")).thenReturn("acme");
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "bob", MembershipStatus.ACTIVE)).thenReturn(true);

        FolderShare share = service.grantFolderAccess("f1", "owner", "bob", null, SharePermission.VIEW);

        assertEquals(SharePermission.VIEW, share.getPermission());
    }

    @Test
    void externalGrantIsBlockedWhenTheOrgDisallowsIt() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        Organization acme = org("acme");
        acme.setName("Acme Labs");
        acme.setAllowExternalSharing(false);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(currentOrgResolver.resolve("owner")).thenReturn("acme");
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "outsider", MembershipStatus.ACTIVE)).thenReturn(false);
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(acme));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.grantFolderAccess("f1", "owner", "outsider", null, SharePermission.VIEW));
        assertEquals(403, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Acme Labs"));
    }

    @Test
    void externalGrantIsAllowedWhenTheOrgExplicitlyAllowsIt() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        Organization acme = org("acme");
        acme.setAllowExternalSharing(true);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(usersRepository.findById("outsider")).thenReturn(Optional.of(user("outsider")));
        when(currentOrgResolver.resolve("owner")).thenReturn("acme");
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "outsider", MembershipStatus.ACTIVE)).thenReturn(false);
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(acme));

        FolderShare share = service.grantFolderAccess("f1", "owner", "outsider", null, SharePermission.VIEW);

        assertEquals(SharePermission.VIEW, share.getPermission());
    }

    @Test
    void sharingWithAnOrgYouDoNotBelongToIsRejected() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("otherOrg", "owner", MembershipStatus.ACTIVE)).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.grantFolderAccess("f1", "owner", null, "otherOrg", SharePermission.VIEW));
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void sharingWithYourOwnOrgIsAllowed() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        Organization acme = org("acme");
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(acme));
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "owner", MembershipStatus.ACTIVE)).thenReturn(true);

        FolderShare share = service.grantFolderAccess("f1", "owner", null, "acme", SharePermission.VIEW);

        assertEquals(acme, share.getSharedWithOrg());
    }

    // ---- one active share per target (raise/lower never leaves a duplicate) --------

    @Test
    void raisingAUsersPermissionRevokesTheirOldShareRowInstadOfLeavingADuplicate() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        FolderShare oldViewShare = folderShare("old-view", f, user("bob"), null, SharePermission.VIEW, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));
        when(folderShareRepository.findByFolder_IdAndSharedWithUser_IdAndRevokedAtIsNull("f1", "bob"))
                .thenReturn(List.of(oldViewShare));

        FolderShare newEditShare = service.grantFolderAccess("f1", "owner", "bob", null, SharePermission.EDIT);

        assertNotNull(oldViewShare.getRevokedAt());
        assertEquals(SharePermission.EDIT, newEditShare.getPermission());
        assertNull(newEditShare.getRevokedAt());
    }

    @Test
    void loweringAUsersPermissionViaAFreshGrantAlsoRevokesTheOldRow() {
        // downgradeFolderShare (a PATCH on the same row) is the normal lowering path,
        // but grantFolderAccess must stay safe even if a lower permission is granted
        // fresh instead -- same "exactly one active row" invariant either direction.
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        FolderShare oldEditShare = folderShare("old-edit", f, user("bob"), null, SharePermission.EDIT, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));
        when(folderShareRepository.findByFolder_IdAndSharedWithUser_IdAndRevokedAtIsNull("f1", "bob"))
                .thenReturn(List.of(oldEditShare));

        FolderShare newViewShare = service.grantFolderAccess("f1", "owner", "bob", null, SharePermission.VIEW);

        assertNotNull(oldEditShare.getRevokedAt());
        assertEquals(SharePermission.VIEW, newViewShare.getPermission());
    }

    @Test
    void reGrantingAnOrgSharesPermissionRevokesTheOldOrgShareRow() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        Organization acme = org("acme");
        FolderShare oldOrgShare = folderShare("old-org", f, null, acme, SharePermission.VIEW, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(acme));
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "owner", MembershipStatus.ACTIVE)).thenReturn(true);
        when(folderShareRepository.findByFolder_IdAndSharedWithOrg_IdAndRevokedAtIsNull("f1", "acme"))
                .thenReturn(List.of(oldOrgShare));

        FolderShare newOrgShare = service.grantFolderAccess("f1", "owner", null, "acme", SharePermission.EDIT);

        assertNotNull(oldOrgShare.getRevokedAt());
        assertEquals(SharePermission.EDIT, newOrgShare.getPermission());
    }

    @Test
    void grantingToADifferentUserNeverTouchesSomeoneElsesExistingShare() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        FolderShare carolsShare = folderShare("carols-share", f, user("carol"), null, SharePermission.VIEW, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));
        // Bob has no existing share -- only Carol's (unrelated) share exists on this folder.
        when(folderShareRepository.findByFolder_IdAndSharedWithUser_IdAndRevokedAtIsNull("f1", "bob"))
                .thenReturn(List.of());

        service.grantFolderAccess("f1", "owner", "bob", null, SharePermission.VIEW);

        assertNull(carolsShare.getRevokedAt());
    }

    @Test
    void raisingASketchSharesPermissionRevokesTheOldRowToo() {
        Users owner = user("owner");
        Sketch s = sketch("s1", owner, null);
        SketchShare oldViewShare = new SketchShare();
        oldViewShare.setId("old-view");
        oldViewShare.setSketch(s);
        oldViewShare.setSharedWithUser(user("bob"));
        oldViewShare.setPermission(SharePermission.VIEW);
        when(sketchRepository.findById("s1")).thenReturn(Optional.of(s));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(usersRepository.findById("bob")).thenReturn(Optional.of(user("bob")));
        when(sketchShareRepository.findBySketch_IdAndSharedWithUser_IdAndRevokedAtIsNull("s1", "bob"))
                .thenReturn(List.of(oldViewShare));

        SketchShare newEditShare = service.grantSketchAccess("s1", "owner", "bob", null, SharePermission.EDIT);

        assertNotNull(oldViewShare.getRevokedAt());
        assertEquals(SharePermission.EDIT, newEditShare.getPermission());
    }

    // ---- listFolderShares / listSketchShares --------------------------------

    @Test
    void listFolderSharesRequiresManageAccess() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1")).thenReturn(List.of());

        assertThrows(ResponseStatusException.class, () -> service.listFolderShares("f1", "stranger"));
    }

    @Test
    void listFolderSharesReturnsActiveSharesForTheOwner() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        FolderShare share = folderShare("s1", f, user("bob"), null, SharePermission.VIEW, null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(folderShareRepository.findByFolder_IdAndRevokedAtIsNull("f1")).thenReturn(List.of(share));

        assertEquals(List.of(share), service.listFolderShares("f1", "owner"));
    }

    // ---- share links ("General access") ------------------------------------

    private static OrgMembership membership(Organization org, Users user) {
        OrgMembership m = new OrgMembership();
        m.setOrg(org);
        m.setUser(user);
        m.setStatus(MembershipStatus.ACTIVE);
        return m;
    }

    @Test
    void createShareLinkRequiresManageAccessOnTheResource() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));

        assertThrows(ResponseStatusException.class,
                () -> service.createShareLink(ResourceType.FOLDER, "f1", "stranger", SharePermission.VIEW, null));
    }

    @Test
    void publicLinkIsBlockedWhenTheCreatorsActiveOrgDisallowsExternalSharing() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        Organization acme = org("acme");
        acme.setName("Acme Labs");
        acme.setAllowExternalSharing(false);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(currentOrgResolver.resolve("owner")).thenReturn("acme");
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(acme));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.createShareLink(ResourceType.FOLDER, "f1", "owner", SharePermission.VIEW, null));
        assertEquals(403, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Acme Labs"));
    }

    @Test
    void publicLinkIsAllowedWhenExternalSharingIsOn() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        Organization acme = org("acme");
        acme.setAllowExternalSharing(true);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(currentOrgResolver.resolve("owner")).thenReturn("acme");
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(acme));

        ResourceShareLink link = service.createShareLink(ResourceType.FOLDER, "f1", "owner", SharePermission.VIEW, null);

        assertNull(link.getRestrictedToOrg());
        assertNotNull(link.getToken());
    }

    @Test
    void orgRestrictedLinkRequiresTheCreatorBelongToThatOrg() {
        Folder f = folder("f1", user("owner"), null);
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "owner", MembershipStatus.ACTIVE)).thenReturn(false);

        assertThrows(ResponseStatusException.class,
                () -> service.createShareLink(ResourceType.FOLDER, "f1", "owner", SharePermission.VIEW, "acme"));
    }

    @Test
    void creatingANewLinkRevokesThePriorActiveOne() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        Organization acme = org("acme");
        acme.setAllowExternalSharing(true);
        ResourceShareLink existing = new ResourceShareLink();
        existing.setId("old-link");
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(usersRepository.findById("owner")).thenReturn(Optional.of(owner));
        when(currentOrgResolver.resolve("owner")).thenReturn("acme");
        when(organizationRepository.findById("acme")).thenReturn(Optional.of(acme));
        when(resourceShareLinkRepository.findByResourceTypeAndResourceIdAndRevokedAtIsNull("FOLDER", "f1"))
                .thenReturn(Optional.of(existing));

        service.createShareLink(ResourceType.FOLDER, "f1", "owner", SharePermission.EDIT, null);

        assertNotNull(existing.getRevokedAt());
    }

    @Test
    void resolvingAnUnknownOrRevokedTokenIs404() {
        when(resourceShareLinkRepository.findByTokenAndRevokedAtIsNull("bad-token")).thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.resolveShareLink("bad-token", "someone"));
        assertEquals(404, ex.getStatusCode().value());
    }

    @Test
    void resolvingAnOrgRestrictedLinkRejectsANonMember() {
        Organization acme = org("acme");
        acme.setName("Acme Labs");
        ResourceShareLink link = new ResourceShareLink();
        link.setResourceType("SKETCH");
        link.setResourceId("s1");
        link.setPermission(SharePermission.VIEW);
        link.setRestrictedToOrg(acme);
        when(resourceShareLinkRepository.findByTokenAndRevokedAtIsNull("tok")).thenReturn(Optional.of(link));
        when(orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus("acme", "outsider", MembershipStatus.ACTIVE)).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.resolveShareLink("tok", "outsider"));
        assertEquals(403, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Acme Labs"));
    }

    @Test
    void resolvingAValidLinkProvisionsAShareForTheCaller() {
        Users owner = user("owner");
        Sketch s = sketch("s1", owner, null);
        Users linkCreator = user("owner");
        ResourceShareLink link = new ResourceShareLink();
        link.setResourceType("SKETCH");
        link.setResourceId("s1");
        link.setPermission(SharePermission.EDIT);
        link.setCreatedBy(linkCreator);
        when(resourceShareLinkRepository.findByTokenAndRevokedAtIsNull("tok")).thenReturn(Optional.of(link));
        when(sketchRepository.findById("s1")).thenReturn(Optional.of(s));
        when(sketchShareRepository.findBySketch_IdAndRevokedAtIsNull("s1")).thenReturn(List.of());
        when(usersRepository.findById("visitor")).thenReturn(Optional.of(user("visitor")));

        ShareLinkResolution resolution = service.resolveShareLink("tok", "visitor");

        assertEquals(ResourceType.SKETCH, resolution.resourceType());
        assertEquals("s1", resolution.resourceId());
        verify(sketchShareRepository).save(any(SketchShare.class));
    }

    @Test
    void resolvingALinkIsANoOpWhenTheCallerAlreadyHasEnoughAccess() {
        Users owner = user("owner");
        Sketch s = sketch("s1", owner, null);
        ResourceShareLink link = new ResourceShareLink();
        link.setResourceType("SKETCH");
        link.setResourceId("s1");
        link.setPermission(SharePermission.VIEW);
        link.setCreatedBy(owner);
        when(resourceShareLinkRepository.findByTokenAndRevokedAtIsNull("tok")).thenReturn(Optional.of(link));
        when(sketchRepository.findById("s1")).thenReturn(Optional.of(s));

        // The owner opening their own link already has EDIT (>= VIEW) -- no share row needed.
        service.resolveShareLink("tok", "owner");

        verify(sketchShareRepository, never()).save(any());
    }

    @Test
    void revokeShareLinkTurnsOffGeneralAccessWithoutTouchingAlreadyGrantedShares() {
        Folder f = folder("f1", user("owner"), null);
        ResourceShareLink link = new ResourceShareLink();
        link.setId("link1");
        when(folderRepository.findById("f1")).thenReturn(Optional.of(f));
        when(resourceShareLinkRepository.findByResourceTypeAndResourceIdAndRevokedAtIsNull("FOLDER", "f1"))
                .thenReturn(Optional.of(link));

        service.revokeShareLink(ResourceType.FOLDER, "f1", "owner");

        assertNotNull(link.getRevokedAt());
    }

    // ---- listSharedWithMe ----------------------------------------------------

    @Test
    void listSharedWithMeReturnsEmptyPageWhenNothingIsShared() {
        when(orgMembershipRepository.findByUser_IdAndStatus("bob", MembershipStatus.ACTIVE)).thenReturn(List.of());
        when(folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of());
        when(sketchShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of());

        Page<Sketch> page = service.listSharedWithMe("bob", null, org.springframework.data.domain.PageRequest.of(0, 10));

        assertTrue(page.isEmpty());
    }

    @Test
    void listSharedWithMeIncludesADirectlySharedSketch() {
        Users owner = user("owner");
        Sketch shared = sketch("s1", owner, null);
        SketchShare share = new SketchShare();
        share.setSketch(shared);
        when(orgMembershipRepository.findByUser_IdAndStatus("bob", MembershipStatus.ACTIVE)).thenReturn(List.of());
        when(folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of());
        when(sketchShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of(share));
        org.springframework.data.domain.PageRequest pageable = org.springframework.data.domain.PageRequest.of(0, 10);
        org.springframework.data.domain.Page<Sketch> expected =
                new org.springframework.data.domain.PageImpl<>(List.of(shared));
        when(sketchRepository.findSharedWithMe(eq("bob"), any(), eq(List.of("s1")), any(), eq(pageable)))
                .thenReturn(expected);

        Page<Sketch> page = service.listSharedWithMe("bob", null, pageable);

        assertEquals(List.of(shared), page.getContent());
    }

    @Test
    void listSharedWithMeIncludesASketchSharedWithAnActiveOrgMembership() {
        Users owner = user("owner");
        Organization acme = org("acme");
        Sketch shared = sketch("s1", owner, null);
        SketchShare orgShare = new SketchShare();
        orgShare.setSketch(shared);
        when(orgMembershipRepository.findByUser_IdAndStatus("bob", MembershipStatus.ACTIVE))
                .thenReturn(List.of(membership(acme, user("bob"))));
        when(folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of());
        when(folderShareRepository.findBySharedWithOrg_IdInAndRevokedAtIsNull(List.of("acme"))).thenReturn(List.of());
        when(sketchShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of());
        when(sketchShareRepository.findBySharedWithOrg_IdInAndRevokedAtIsNull(List.of("acme"))).thenReturn(List.of(orgShare));
        org.springframework.data.domain.PageRequest pageable = org.springframework.data.domain.PageRequest.of(0, 10);
        when(sketchRepository.findSharedWithMe(eq("bob"), any(), eq(List.of("s1")), any(), eq(pageable)))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(shared)));

        Page<Sketch> page = service.listSharedWithMe("bob", null, pageable);

        assertEquals(List.of(shared), page.getContent());
    }

    @Test
    void listSharedWithMeExpandsASharedFolderToItsDescendants() {
        Users owner = user("owner");
        Folder root = folder("root", owner, null);
        Folder child = folder("child", owner, root);
        FolderShare share = folderShare("fs1", root, user("bob"), null, SharePermission.VIEW, null);
        when(orgMembershipRepository.findByUser_IdAndStatus("bob", MembershipStatus.ACTIVE)).thenReturn(List.of());
        when(folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of(share));
        when(folderRepository.findByParentFolder_IdIn(Set.of("root"))).thenReturn(List.of(child));
        when(folderRepository.findByParentFolder_IdIn(Set.of("child"))).thenReturn(List.of());
        when(sketchShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of());
        org.springframework.data.domain.PageRequest pageable = org.springframework.data.domain.PageRequest.of(0, 10);
        when(sketchRepository.findSharedWithMe(eq("bob"), any(), any(), any(), eq(pageable)))
                .thenReturn(org.springframework.data.domain.Page.empty(pageable));

        service.listSharedWithMe("bob", null, pageable);

        ArgumentMatcher<List<String>> containsBoth = ids -> ids.containsAll(List.of("root", "child"));
        verify(sketchRepository).findSharedWithMe(eq("bob"), argThat(containsBoth), any(), any(), eq(pageable));
    }

    // ---- listSharedFolders (sidebar "Shared with me" tree) -------------------

    @Test
    void listSharedFoldersReturnsADirectlySharedFolder() {
        Users owner = user("owner");
        Folder f = folder("f1", owner, null);
        FolderShare share = folderShare("fs1", f, user("bob"), null, SharePermission.VIEW, null);
        when(orgMembershipRepository.findByUser_IdAndStatus("bob", MembershipStatus.ACTIVE)).thenReturn(List.of());
        when(folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of(share));

        List<FolderShare> result = service.listSharedFolders("bob");

        assertEquals(List.of(share), result);
    }

    @Test
    void listSharedFoldersDoesNotIncludeADescendantFolderItself() {
        // Only the directly-shared folder is its own sidebar node -- a descendant folder
        // inherits ACCESS (see listSharedWithMe) but isn't listed as a separate tree entry.
        Users owner = user("owner");
        Folder root = folder("root", owner, null);
        FolderShare share = folderShare("fs1", root, user("bob"), null, SharePermission.VIEW, null);
        when(orgMembershipRepository.findByUser_IdAndStatus("bob", MembershipStatus.ACTIVE)).thenReturn(List.of());
        when(folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of(share));

        List<FolderShare> result = service.listSharedFolders("bob");

        assertEquals(1, result.size());
        assertEquals("root", result.get(0).getFolder().getId());
        verify(folderRepository, never()).findByParentFolder_IdIn(any());
    }

    @Test
    void listSharedFoldersDedupesAFolderSharedBothDirectlyAndViaOrg() {
        Users owner = user("owner");
        Organization acme = org("acme");
        Folder f = folder("f1", owner, null);
        FolderShare directShare = folderShare("fs1", f, user("bob"), null, SharePermission.VIEW, null);
        FolderShare orgShare = folderShare("fs2", f, null, acme, SharePermission.EDIT, null);
        when(orgMembershipRepository.findByUser_IdAndStatus("bob", MembershipStatus.ACTIVE))
                .thenReturn(List.of(membership(acme, user("bob"))));
        when(folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull("bob")).thenReturn(List.of(directShare));
        when(folderShareRepository.findBySharedWithOrg_IdInAndRevokedAtIsNull(List.of("acme"))).thenReturn(List.of(orgShare));

        List<FolderShare> result = service.listSharedFolders("bob");

        assertEquals(1, result.size());
        assertEquals("fs1", result.get(0).getId());
    }
}
