package com.scisketch.render.access;

import com.scisketch.render.modal.Folder;
import com.scisketch.render.modal.FolderShare;
import com.scisketch.render.modal.MembershipStatus;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The sharing engine: resolves effective access to a folder/sketch, enforces
 * the permission ceiling on new grants, and supports lineage-tracked
 * cascading revocation. See the design artifact / DOCUMENTATION.md §11 for
 * the full rationale behind each rule below. This is the one place any of
 * this logic lives — controllers call {@link #requireAccess} and the
 * grant/revoke methods, never re-derive access themselves.
 *
 * <p><b>Folder-inheritance rule: highest grant wins, not closest.</b> Effective
 * access to a folder (and everything under it) is the MAX permission found
 * across the folder itself and every ancestor folder's shares — a broader
 * share only adds access, it never overrides a narrower one already granted.
 * Folder depth is expected shallow, so this is a plain Java walk over
 * {@code getParentFolder()}, not a native recursive CTE — simpler and
 * equally correct at this scale; the CTE is a documented later optimization,
 * not built here.</p>
 *
 * <p><b>Privilege ceiling:</b> a granter who is not the resource owner can
 * never grant a permission higher than their own resolved access. The owner
 * is the one unbounded ceiling.</p>
 *
 * <p><b>Cascading revocation:</b> every share optionally records the specific
 * upstream share that justified its creation ({@code derivedFromShare}).
 * Revoking/downgrading a share defaults to touching only that one row;
 * passing {@code cascade=true} walks every share transitively derived from
 * it (via repository lookups, ignoring each node's own revoked state so the
 * walk can pass through an already-revoked intermediate node) and
 * revokes/clamps them too — pruning a subtree as soon as it's already within
 * the new bound, since the ceiling rule guarantees a descendant's permission
 * can never exceed its parent's at grant time.</p>
 */
@Service
public class AccessControlService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final FolderRepository folderRepository;
    private final SketchRepository sketchRepository;
    private final FolderShareRepository folderShareRepository;
    private final SketchShareRepository sketchShareRepository;
    private final OrgMembershipRepository orgMembershipRepository;
    private final OrganizationRepository organizationRepository;
    private final UsersRepository usersRepository;
    private final CurrentOrgResolver currentOrgResolver;
    private final ResourceShareLinkRepository resourceShareLinkRepository;

    public AccessControlService(FolderRepository folderRepository,
            SketchRepository sketchRepository,
            FolderShareRepository folderShareRepository,
            SketchShareRepository sketchShareRepository,
            OrgMembershipRepository orgMembershipRepository,
            OrganizationRepository organizationRepository,
            UsersRepository usersRepository,
            CurrentOrgResolver currentOrgResolver,
            ResourceShareLinkRepository resourceShareLinkRepository) {
        this.folderRepository = folderRepository;
        this.sketchRepository = sketchRepository;
        this.folderShareRepository = folderShareRepository;
        this.sketchShareRepository = sketchShareRepository;
        this.orgMembershipRepository = orgMembershipRepository;
        this.organizationRepository = organizationRepository;
        this.usersRepository = usersRepository;
        this.currentOrgResolver = currentOrgResolver;
        this.resourceShareLinkRepository = resourceShareLinkRepository;
    }

    // ---- resolution -----------------------------------------------------

    public AccessLevel resolveFolderAccess(String folderId, String userId) {
        Folder folder = folderRepository.findById(folderId).orElse(null);
        return folder == null ? AccessLevel.NONE : resolveFolderAccess(folder, userId);
    }

    private AccessLevel resolveFolderAccess(Folder folder, String userId) {
        if (folder.getOwner().getId().equals(userId)) {
            return AccessLevel.EDIT;
        }
        AccessLevel best = AccessLevel.NONE;
        Folder current = folder;
        while (current != null) {
            for (FolderShare share : folderShareRepository.findByFolder_IdAndRevokedAtIsNull(current.getId())) {
                best = AccessLevel.max(best, grantedLevel(share.getSharedWithUser(), share.getSharedWithOrg(),
                        share.getPermission(), userId));
            }
            current = current.getParentFolder();
        }
        return best;
    }

    public AccessLevel resolveSketchAccess(String sketchId, String userId) {
        Sketch sketch = sketchRepository.findById(sketchId).orElse(null);
        if (sketch == null) {
            return AccessLevel.NONE;
        }
        if (sketch.getOwner().getId().equals(userId)) {
            return AccessLevel.EDIT;
        }
        AccessLevel best = AccessLevel.NONE;
        for (SketchShare share : sketchShareRepository.findBySketch_IdAndRevokedAtIsNull(sketchId)) {
            best = AccessLevel.max(best, grantedLevel(share.getSharedWithUser(), share.getSharedWithOrg(),
                    share.getPermission(), userId));
        }
        if (sketch.getFolder() != null) {
            best = AccessLevel.max(best, resolveFolderAccess(sketch.getFolder(), userId));
        }
        return best;
    }

    private AccessLevel grantedLevel(Users sharedWithUser, Organization sharedWithOrg, SharePermission permission,
            String callerId) {
        if (sharedWithUser != null && sharedWithUser.getId().equals(callerId)) {
            return toAccessLevel(permission);
        }
        if (sharedWithOrg != null
                && orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(sharedWithOrg.getId(), callerId, MembershipStatus.ACTIVE)) {
            return toAccessLevel(permission);
        }
        return AccessLevel.NONE;
    }

    private static AccessLevel toAccessLevel(SharePermission permission) {
        return permission == SharePermission.EDIT ? AccessLevel.EDIT : AccessLevel.VIEW;
    }

    /** The controller-facing choke point — 404 for an unknown resource, 403 for insufficient access. */
    public void requireAccess(ResourceType type, String resourceId, String userId, AccessLevel minLevel) {
        boolean exists = type == ResourceType.FOLDER
                ? folderRepository.existsById(resourceId)
                : sketchRepository.existsById(resourceId);
        if (!exists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found");
        }
        AccessLevel level = type == ResourceType.FOLDER
                ? resolveFolderAccess(resourceId, userId)
                : resolveSketchAccess(resourceId, userId);
        if (!level.atLeast(minLevel)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
    }

    // ---- granting ---------------------------------------------------------

    public FolderShare grantFolderAccess(String folderId, String granterId, String granteeUserId, String granteeOrgId,
            SharePermission permission) {
        Folder folder = folderRepository.findById(folderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Folder not found"));
        assertSharingAllowed(granterId, granteeUserId, granteeOrgId);

        boolean granterIsOwner = folder.getOwner().getId().equals(granterId);
        FolderShare derivedFrom = null;
        if (!granterIsOwner) {
            AccessLevel granterLevel = resolveFolderAccess(folder, granterId);
            if (!granterLevel.atLeast(toAccessLevel(permission))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot grant a permission you don't hold");
            }
            derivedFrom = findJustifyingFolderShare(folder, granterId, permission);
        }

        // Enforce "one active share per target": raising or lowering someone's
        // permission always replaces their existing row rather than leaving an
        // orphaned duplicate behind at the old permission -- see the docstring below.
        revokeExistingFolderShareForTarget(folder.getId(), granteeUserId, granteeOrgId, granterId);

        FolderShare share = new FolderShare();
        share.setFolder(folder);
        applyTarget(share, granteeUserId, granteeOrgId);
        share.setPermission(permission);
        share.setSharedBy(requireUser(granterId));
        share.setDerivedFromShare(derivedFrom);
        return folderShareRepository.save(share);
    }

    /** A person (or org) never holds more than one active share on the same folder at
     * once. Without this, "raise VIEW to EDIT" (a fresh grant, since there's no
     * upsert -- see the class docstring) left the old VIEW row active alongside the
     * new EDIT one: the share dialog then listed the same person twice, and worse,
     * revoking the EDIT row later didn't actually remove their access at all -- the
     * orphaned VIEW row silently kept granting it. Found via the client asking "why
     * does the same person show up twice after I raised their permission." Not
     * cascading here: this mirrors every other non-cascade revoke in this class --
     * the old row is simply retired, its own lineage children (if any) are untouched. */
    private void revokeExistingFolderShareForTarget(String folderId, String granteeUserId, String granteeOrgId, String actorId) {
        List<FolderShare> existing = granteeUserId != null
                ? folderShareRepository.findByFolder_IdAndSharedWithUser_IdAndRevokedAtIsNull(folderId, granteeUserId)
                : folderShareRepository.findByFolder_IdAndSharedWithOrg_IdAndRevokedAtIsNull(folderId, granteeOrgId);
        if (existing.isEmpty()) {
            return;
        }
        Users actor = requireUser(actorId);
        for (FolderShare old : existing) {
            old.setRevokedAt(LocalDateTime.now());
            old.setRevokedBy(actor);
            folderShareRepository.save(old);
        }
    }

    public SketchShare grantSketchAccess(String sketchId, String granterId, String granteeUserId, String granteeOrgId,
            SharePermission permission) {
        Sketch sketch = sketchRepository.findById(sketchId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sketch not found"));
        assertSharingAllowed(granterId, granteeUserId, granteeOrgId);

        boolean granterIsOwner = sketch.getOwner().getId().equals(granterId);
        if (!granterIsOwner) {
            AccessLevel granterLevel = resolveSketchAccess(sketchId, granterId);
            if (!granterLevel.atLeast(toAccessLevel(permission))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot grant a permission you don't hold");
            }
        }

        // Same "one active share per target" enforcement as grantFolderAccess -- see
        // that method's docstring for the duplicate-listing / incomplete-revoke bug
        // this closes.
        revokeExistingSketchShareForTarget(sketchId, granteeUserId, granteeOrgId, granterId);

        SketchShare share = new SketchShare();
        share.setSketch(sketch);
        applyTarget(share, granteeUserId, granteeOrgId);
        share.setPermission(permission);
        share.setSharedBy(requireUser(granterId));
        // Sketch-level lineage only tracks direct sketch_shares provenance, not a
        // folder-inherited one -- a sketch share derived from folder access has no
        // single upstream sketch_shares row to point at, so it's left a root grant.
        share.setDerivedFromShare(findJustifyingSketchShare(sketchId, granterId, permission));
        return sketchShareRepository.save(share);
    }

    private void revokeExistingSketchShareForTarget(String sketchId, String granteeUserId, String granteeOrgId, String actorId) {
        List<SketchShare> existing = granteeUserId != null
                ? sketchShareRepository.findBySketch_IdAndSharedWithUser_IdAndRevokedAtIsNull(sketchId, granteeUserId)
                : sketchShareRepository.findBySketch_IdAndSharedWithOrg_IdAndRevokedAtIsNull(sketchId, granteeOrgId);
        if (existing.isEmpty()) {
            return;
        }
        Users actor = requireUser(actorId);
        for (SketchShare old : existing) {
            old.setRevokedAt(LocalDateTime.now());
            old.setRevokedBy(actor);
            sketchShareRepository.save(old);
        }
    }

    /** Finds ANY currently-active share (direct on this folder or an ancestor)
     * held by granterId with permission >= the one being granted -- used purely
     * as cascade provenance, so any qualifying share is as good as the
     * "highest" one. Returns null if none is found (e.g. the granter's access
     * came from folder inheritance while granting on the folder itself, or from
     * a combination of shares) -- a root-ish grant with no traceable lineage is
     * still a valid, safe share; it just won't be reachable by a future
     * cascade, a minor limitation rather than a correctness bug. */
    private FolderShare findJustifyingFolderShare(Folder folder, String granterId, SharePermission permission) {
        Folder current = folder;
        while (current != null) {
            for (FolderShare share : folderShareRepository.findByFolder_IdAndRevokedAtIsNull(current.getId())) {
                if (grantedLevel(share.getSharedWithUser(), share.getSharedWithOrg(), share.getPermission(), granterId)
                        .atLeast(toAccessLevel(permission))) {
                    return share;
                }
            }
            current = current.getParentFolder();
        }
        return null;
    }

    private SketchShare findJustifyingSketchShare(String sketchId, String granterId, SharePermission permission) {
        for (SketchShare share : sketchShareRepository.findBySketch_IdAndRevokedAtIsNull(sketchId)) {
            if (grantedLevel(share.getSharedWithUser(), share.getSharedWithOrg(), share.getPermission(), granterId)
                    .atLeast(toAccessLevel(permission))) {
                return share;
            }
        }
        return null;
    }

    /** Enforces two org-level rules, shared by both grant methods (DRY -- one
     * place, not duplicated per resource type):
     * <ul>
     * <li>Sharing with an org ({@code granteeOrgId} set) is only allowed with
     * an org the granter actually belongs to -- "Everyone at my org," never an
     * arbitrary org id.</li>
     * <li>Sharing with a person ({@code granteeUserId} set) who is <b>not</b> an
     * active member of the granter's currently active org is "external
     * sharing," which the org's {@code allowExternalSharing} flag gates --
     * see DOCUMENTATION.md §11 (this was the deferred enforcement gap).</li>
     * </ul>
     * A granter with no resolvable active org (should not happen in practice --
     * every user always has a home org -- but not impossible for an edge-case
     * session) has no policy to enforce against, so this fails open rather than
     * blocking sharing entirely on an unrelated resolution gap. */
    private void assertSharingAllowed(String granterId, String granteeUserId, String granteeOrgId) {
        if (granteeOrgId != null) {
            if (!orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(granteeOrgId, granterId, MembershipStatus.ACTIVE)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only share with an organization you belong to");
            }
            return;
        }

        String activeOrgId = currentOrgResolver.resolve(granterId);
        if (activeOrgId == null) {
            return;
        }
        boolean targetIsActiveMember =
                orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(activeOrgId, granteeUserId, MembershipStatus.ACTIVE);
        if (targetIsActiveMember) {
            return;
        }
        Organization activeOrg = organizationRepository.findById(activeOrgId).orElse(null);
        if (activeOrg != null && !activeOrg.isAllowExternalSharing()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "External sharing is off for " + activeOrg.getName()
                            + " -- ask an admin to enable it, or share with someone in your organization instead");
        }
    }

    // ---- listing (the share dialog's "People with access") ------------------

    public List<FolderShare> listFolderShares(String folderId, String userId) {
        Folder folder = folderRepository.findById(folderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Folder not found"));
        requireCanManageShare(folder, userId);
        return folderShareRepository.findByFolder_IdAndRevokedAtIsNull(folderId);
    }

    public List<SketchShare> listSketchShares(String sketchId, String userId) {
        Sketch sketch = sketchRepository.findById(sketchId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sketch not found"));
        requireCanManageShare(sketch, userId);
        return sketchShareRepository.findBySketch_IdAndRevokedAtIsNull(sketchId);
    }

    private void applyTarget(FolderShare share, String granteeUserId, String granteeOrgId) {
        if ((granteeUserId == null) == (granteeOrgId == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Share exactly one of a user or an org");
        }
        if (granteeUserId != null) {
            share.setSharedWithUser(requireUser(granteeUserId));
        } else {
            share.setSharedWithOrg(requireOrg(granteeOrgId));
        }
    }

    private void applyTarget(SketchShare share, String granteeUserId, String granteeOrgId) {
        if ((granteeUserId == null) == (granteeOrgId == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Share exactly one of a user or an org");
        }
        if (granteeUserId != null) {
            share.setSharedWithUser(requireUser(granteeUserId));
        } else {
            share.setSharedWithOrg(requireOrg(granteeOrgId));
        }
    }

    // ---- revoking / downgrading --------------------------------------------

    public void revokeFolderShare(String shareId, String actingUserId, boolean cascade) {
        FolderShare share = folderShareRepository.findById(shareId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share not found"));
        requireCanManageShare(share.getFolder(), actingUserId);
        applyFolderPermissionCeiling(share, null, actingUserId, cascade);
    }

    public void downgradeFolderShare(String shareId, SharePermission newPermission, String actingUserId, boolean cascade) {
        FolderShare share = folderShareRepository.findById(shareId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share not found"));
        requireCanManageShare(share.getFolder(), actingUserId);
        if (share.getRevokedAt() == null && newPermission.ordinal() > share.getPermission().ordinal()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "downgrade cannot raise a permission -- use grant() for that");
        }
        applyFolderPermissionCeiling(share, newPermission, actingUserId, cascade);
    }

    /** Owner or EDIT-level access on the resource is required to manage (revoke/downgrade)
     * any of its shares -- this was missing entirely until an end-to-end check surfaced it:
     * any authenticated user could revoke an arbitrary shareId with no relationship to the
     * resource at all. Deliberately not gated by the ceiling itself (unlike granting) since
     * managing an existing share isn't "creating a new permission," just withdrawing one. */
    private void requireCanManageShare(Folder folder, String actingUserId) {
        if (folder.getOwner().getId().equals(actingUserId)) {
            return;
        }
        if (!resolveFolderAccess(folder, actingUserId).atLeast(AccessLevel.EDIT)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
    }

    /** newPermission == null means full revoke; otherwise a downgrade clamp. */
    private void applyFolderPermissionCeiling(FolderShare share, SharePermission newPermission, String actingUserId,
            boolean cascade) {
        Users actor = requireUser(actingUserId);
        if (newPermission == null) {
            if (share.getRevokedAt() == null) {
                share.setRevokedAt(LocalDateTime.now());
                share.setRevokedBy(actor);
                folderShareRepository.save(share);
            }
        } else {
            share.setPermission(newPermission);
            folderShareRepository.save(share);
        }

        if (!cascade) {
            return;
        }
        // bound == NONE (full revoke) always cascades unconditionally -- every
        // stored permission (VIEW/EDIT) exceeds NONE, so there's no "already
        // compliant" case to prune. A downgrade only recurses into a child that
        // currently exceeds the new bound; a child already within it is pruned,
        // since the ceiling-at-grant-time invariant guarantees every descendant
        // of a compliant child is transitively compliant too.
        AccessLevel bound = newPermission == null ? AccessLevel.NONE : toAccessLevel(newPermission);
        for (FolderShare child : folderShareRepository.findByDerivedFromShare_Id(share.getId())) {
            if (bound == AccessLevel.NONE) {
                applyFolderPermissionCeiling(child, null, actingUserId, true);
            } else if (child.getPermission().ordinal() > newPermission.ordinal()) {
                applyFolderPermissionCeiling(child, newPermission, actingUserId, true);
            }
        }
    }

    public void revokeSketchShare(String shareId, String actingUserId, boolean cascade) {
        SketchShare share = sketchShareRepository.findById(shareId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share not found"));
        requireCanManageShare(share.getSketch(), actingUserId);
        applySketchPermissionCeiling(share, null, actingUserId, cascade);
    }

    public void downgradeSketchShare(String shareId, SharePermission newPermission, String actingUserId, boolean cascade) {
        SketchShare share = sketchShareRepository.findById(shareId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Share not found"));
        requireCanManageShare(share.getSketch(), actingUserId);
        if (share.getRevokedAt() == null && newPermission.ordinal() > share.getPermission().ordinal()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "downgrade cannot raise a permission -- use grant() for that");
        }
        applySketchPermissionCeiling(share, newPermission, actingUserId, cascade);
    }

    /** Sketch counterpart to the folder overload above — same rule (owner or EDIT). */
    private void requireCanManageShare(Sketch sketch, String actingUserId) {
        if (sketch.getOwner().getId().equals(actingUserId)) {
            return;
        }
        if (!resolveSketchAccess(sketch.getId(), actingUserId).atLeast(AccessLevel.EDIT)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
    }

    private void applySketchPermissionCeiling(SketchShare share, SharePermission newPermission, String actingUserId,
            boolean cascade) {
        Users actor = requireUser(actingUserId);
        if (newPermission == null) {
            if (share.getRevokedAt() == null) {
                share.setRevokedAt(LocalDateTime.now());
                share.setRevokedBy(actor);
                sketchShareRepository.save(share);
            }
        } else {
            share.setPermission(newPermission);
            sketchShareRepository.save(share);
        }

        if (!cascade) {
            return;
        }
        AccessLevel bound = newPermission == null ? AccessLevel.NONE : toAccessLevel(newPermission);
        for (SketchShare child : sketchShareRepository.findByDerivedFromShare_Id(share.getId())) {
            if (bound == AccessLevel.NONE) {
                applySketchPermissionCeiling(child, null, actingUserId, true);
            } else if (child.getPermission().ordinal() > newPermission.ordinal()) {
                applySketchPermissionCeiling(child, newPermission, actingUserId, true);
            }
        }
    }

    // ---- share links ("General access") --------------------------------------

    /** The current active link for a resource, or null if general access is off.
     * Requires the same owner-or-EDIT access as managing named shares. */
    public ResourceShareLink getActiveShareLink(ResourceType type, String resourceId, String userId) {
        requireCanManageShareLink(type, resourceId, userId);
        return resourceShareLinkRepository.findByResourceTypeAndResourceIdAndRevokedAtIsNull(type.name(), resourceId)
                .orElse(null);
    }

    /** Turns general access on (or changes its settings) for a resource. At most one
     * active link exists per resource -- creating a new one revokes any prior one
     * first, same append-only-plus-soft-revoke pattern as named shares, rather than
     * mutating a link's token in place. {@code restrictToOrgId} null means a fully
     * public link (gated by the creator's active org's allowExternalSharing, same
     * rule as sharing with an external person); non-null restricts it to that org's
     * active members and only requires the creator actually belong to it. */
    public ResourceShareLink createShareLink(ResourceType type, String resourceId, String userId,
            SharePermission permission, String restrictToOrgId) {
        requireCanManageShareLink(type, resourceId, userId);

        Organization restrictedToOrg = null;
        if (restrictToOrgId != null) {
            if (!orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(restrictToOrgId, userId, MembershipStatus.ACTIVE)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "You can only restrict a link to an organization you belong to");
            }
            restrictedToOrg = requireOrg(restrictToOrgId);
        } else {
            String activeOrgId = currentOrgResolver.resolve(userId);
            Organization activeOrg = activeOrgId != null ? organizationRepository.findById(activeOrgId).orElse(null) : null;
            if (activeOrg != null && !activeOrg.isAllowExternalSharing()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "External sharing is off for " + activeOrg.getName()
                                + " -- ask an admin to enable it, or restrict the link to your organization instead");
            }
        }

        resourceShareLinkRepository.findByResourceTypeAndResourceIdAndRevokedAtIsNull(type.name(), resourceId)
                .ifPresent(existing -> {
                    existing.setRevokedAt(LocalDateTime.now());
                    resourceShareLinkRepository.save(existing);
                });

        ResourceShareLink link = new ResourceShareLink();
        link.setResourceType(type.name());
        link.setResourceId(resourceId);
        link.setToken(generateLinkToken());
        link.setPermission(permission);
        link.setRestrictedToOrg(restrictedToOrg);
        link.setCreatedBy(requireUser(userId));
        return resourceShareLinkRepository.save(link);
    }

    /** Turns general access back off. Already-granted shares that resolving the link
     * created stay standing -- consistent with how revoke already works everywhere
     * else in this design (explicit, not implicit); see SHARING_LINKS_DESIGN.md. */
    public void revokeShareLink(ResourceType type, String resourceId, String userId) {
        requireCanManageShareLink(type, resourceId, userId);
        resourceShareLinkRepository.findByResourceTypeAndResourceIdAndRevokedAtIsNull(type.name(), resourceId)
                .ifPresent(link -> {
                    link.setRevokedAt(LocalDateTime.now());
                    resourceShareLinkRepository.save(link);
                });
    }

    /** Redeems a share-link token: validates it, then -- if the caller doesn't already
     * have at least the link's permission -- provisions a normal share row for them,
     * exactly as if the link's creator had shared it to them directly. From then on,
     * access checks go through the same resolveFolderAccess/resolveSketchAccess every
     * other share uses; there is no separate "is this link valid" check anywhere else. */
    public ShareLinkResolution resolveShareLink(String token, String userId) {
        ResourceShareLink link = resourceShareLinkRepository.findByTokenAndRevokedAtIsNull(token)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This link is invalid or has been turned off"));

        if (link.getRestrictedToOrg() != null) {
            boolean isMember = orgMembershipRepository.existsByOrg_IdAndUser_IdAndStatus(
                    link.getRestrictedToOrg().getId(), userId, MembershipStatus.ACTIVE);
            if (!isMember) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "This link is only available to members of " + link.getRestrictedToOrg().getName());
            }
        }

        ResourceType type = ResourceType.valueOf(link.getResourceType());
        AccessLevel wanted = toAccessLevel(link.getPermission());
        if (type == ResourceType.FOLDER) {
            if (!resolveFolderAccess(link.getResourceId(), userId).atLeast(wanted)) {
                Folder folder = folderRepository.findById(link.getResourceId())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This folder no longer exists"));
                FolderShare share = new FolderShare();
                share.setFolder(folder);
                share.setSharedWithUser(requireUser(userId));
                share.setPermission(link.getPermission());
                share.setSharedBy(link.getCreatedBy());
                folderShareRepository.save(share);
            }
        } else {
            if (!resolveSketchAccess(link.getResourceId(), userId).atLeast(wanted)) {
                Sketch sketch = sketchRepository.findById(link.getResourceId())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This sketch no longer exists"));
                SketchShare share = new SketchShare();
                share.setSketch(sketch);
                share.setSharedWithUser(requireUser(userId));
                share.setPermission(link.getPermission());
                share.setSharedBy(link.getCreatedBy());
                sketchShareRepository.save(share);
            }
        }
        return new ShareLinkResolution(type, link.getResourceId(), link.getPermission());
    }

    private void requireCanManageShareLink(ResourceType type, String resourceId, String userId) {
        if (type == ResourceType.FOLDER) {
            Folder folder = folderRepository.findById(resourceId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Folder not found"));
            requireCanManageShare(folder, userId);
        } else {
            Sketch sketch = sketchRepository.findById(resourceId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sketch not found"));
            requireCanManageShare(sketch, userId);
        }
    }

    /** 256 bits of entropy, URL-safe -- this token IS the credential (unlike the
     * low-entropy numeric org join code, which only files an approval-gated request).
     * See SHARING_LINKS_DESIGN.md's rationale for why these two can't share a generator. */
    private static String generateLinkToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // ---- "Shared with me" ------------------------------------------------------

    /** Sketches shared with the caller -- directly (workspace-independent, since a
     * direct share is a relationship between two people, not tied to whichever
     * workspace either of them happens to be viewing from), via an org-wide share
     * on the caller's SINGLE currently active workspace only (not every org they
     * belong to -- an org-wide share is scoped to that org's content, so it should
     * only surface while actually viewing that workspace), or inherited from a
     * shared folder (including that folder's descendants) -- excluding anything
     * they own themselves (that's "My files"). Folder depth is expected shallow,
     * so descendants are found with a plain breadth-first widen over parentFolder,
     * same "simpler and equally correct at this scale" tradeoff as the ancestor
     * walk above, not a recursive CTE. */
    public Page<Sketch> listSharedWithMe(String userId, String search, Pageable pageable) {
        SharedScope scope = sharedScope(userId);
        if (scope.isEmpty()) {
            return Page.empty(pageable);
        }
        return sketchRepository.findSharedWithMe(userId, scope.folderIds(), scope.sketchIds(), search, pageable);
    }

    /** Same union as {@link #listSharedWithMe}, restricted to illustrations -- the poster
     * "From illustration" picker's Shared tab. */
    public Page<Sketch> listSharedIllustrationsWithMe(String userId, String search, Pageable pageable) {
        SharedScope scope = sharedScope(userId);
        if (scope.isEmpty()) {
            return Page.empty(pageable);
        }
        return sketchRepository.findSharedIllustrationsWithMe(userId, scope.folderIds(), scope.sketchIds(), search, pageable);
    }

    /**
     * The folders (with descendants) and sketches shared with the caller, resolved exactly as
     * {@link #listSharedWithMe} always has: direct user shares, org shares for the caller's single
     * ACTIVE org, and folders reached through a shared folder. Collections are never empty -- a
     * sentinel that cannot match a real id stands in for "none of this kind" because JPQL's IN
     * rejects an empty collection. {@link SharedScope#isEmpty()} says when both are sentinels.
     */
    public SharedScope sharedScope(String userId) {
        String activeOrgId = currentOrgResolver.resolve(userId);

        Set<String> directFolderIds = new HashSet<>();
        for (FolderShare s : folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull(userId)) {
            directFolderIds.add(s.getFolder().getId());
        }
        if (activeOrgId != null) {
            for (FolderShare s : folderShareRepository.findBySharedWithOrg_IdInAndRevokedAtIsNull(List.of(activeOrgId))) {
                directFolderIds.add(s.getFolder().getId());
            }
        }
        Set<String> allFolderIds = expandFolderIdsWithDescendants(directFolderIds);

        Set<String> sketchIds = new HashSet<>();
        for (SketchShare s : sketchShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull(userId)) {
            sketchIds.add(s.getSketch().getId());
        }
        if (activeOrgId != null) {
            for (SketchShare s : sketchShareRepository.findBySharedWithOrg_IdInAndRevokedAtIsNull(List.of(activeOrgId))) {
                sketchIds.add(s.getSketch().getId());
            }
        }

        boolean empty = allFolderIds.isEmpty() && sketchIds.isEmpty();
        List<String> folderIdParam = allFolderIds.isEmpty() ? List.of("__none__") : List.copyOf(allFolderIds);
        List<String> sketchIdParam = sketchIds.isEmpty() ? List.of("__none__") : List.copyOf(sketchIds);
        return new SharedScope(folderIdParam, sketchIdParam, empty);
    }

    /** Result of {@link #sharedScope}: ready-to-bind id collections plus an emptiness flag. */
    public record SharedScope(List<String> folderIds, List<String> sketchIds, boolean isEmpty) {
    }

    /** The folders directly shared with the caller (not their descendants -- this
     * backs the sidebar's "Shared with me" tree, which shows the shared folder
     * itself as a navigable node, same as an owned folder shows under "Created by
     * me"; a folder reached only by inheritance from an ancestor isn't its own
     * node). One row per distinct folder even if both a direct user-share and an
     * org-share resolve to it -- either share is equally valid as "why you can see
     * this," so the first one found is kept. Direct shares are workspace-independent
     * (always included); an org-wide share only counts while THAT org is the
     * caller's single active workspace -- see listSharedWithMe's matching doc. */
    public List<FolderShare> listSharedFolders(String userId) {
        String activeOrgId = currentOrgResolver.resolve(userId);

        Map<String, FolderShare> byFolderId = new LinkedHashMap<>();
        for (FolderShare s : folderShareRepository.findBySharedWithUser_IdAndRevokedAtIsNull(userId)) {
            byFolderId.putIfAbsent(s.getFolder().getId(), s);
        }
        if (activeOrgId != null) {
            for (FolderShare s : folderShareRepository.findBySharedWithOrg_IdInAndRevokedAtIsNull(List.of(activeOrgId))) {
                byFolderId.putIfAbsent(s.getFolder().getId(), s);
            }
        }
        return List.copyOf(byFolderId.values());
    }

    private Set<String> expandFolderIdsWithDescendants(Set<String> rootFolderIds) {
        Set<String> allIds = new HashSet<>(rootFolderIds);
        Set<String> frontier = new HashSet<>(rootFolderIds);
        int guard = 0;
        while (!frontier.isEmpty() && guard++ < 50) {
            Set<String> next = new HashSet<>();
            for (Folder child : folderRepository.findByParentFolder_IdIn(frontier)) {
                if (allIds.add(child.getId())) {
                    next.add(child.getId());
                }
            }
            frontier = next;
        }
        return allIds;
    }

    // ---- helpers ------------------------------------------------------------

    private Users requireUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    private Organization requireOrg(String orgId) {
        return organizationRepository.findById(orgId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"));
    }
}
