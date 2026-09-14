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
}
