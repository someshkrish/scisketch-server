package com.scisketch.render.repository;

import com.scisketch.render.modal.FolderShare;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface FolderShareRepository extends JpaRepository<FolderShare, String> {
    List<FolderShare> findByFolder_IdAndRevokedAtIsNull(String folderId);

    /** Lineage children of one share, regardless of their own revoked state -- a
     * cascade must be able to walk through an already-revoked intermediate node
     * to reach further descendants. See AccessControlService.revoke. */
    List<FolderShare> findByDerivedFromShare_Id(String shareId);

    /** "Shared with me" listing -- every active folder share naming this user directly,
     * or one of the orgs they're an active member of. See AccessControlService.listSharedWithMe. */
    List<FolderShare> findBySharedWithUser_IdAndRevokedAtIsNull(String userId);

    List<FolderShare> findBySharedWithOrg_IdInAndRevokedAtIsNull(Collection<String> orgIds);

    /** The (at most one, in practice) currently-active share(s) on this folder naming
     * this exact user -- used to enforce "one active share per target" on every grant,
     * so raising/lowering someone's permission always replaces their existing row
     * instead of leaving an orphaned duplicate at the old permission. See
     * AccessControlService.grantFolderAccess. */
    List<FolderShare> findByFolder_IdAndSharedWithUser_IdAndRevokedAtIsNull(String folderId, String userId);

    List<FolderShare> findByFolder_IdAndSharedWithOrg_IdAndRevokedAtIsNull(String folderId, String orgId);
}
