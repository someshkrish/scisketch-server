package com.scisketch.render.repository;

import com.scisketch.render.modal.SketchShare;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface SketchShareRepository extends JpaRepository<SketchShare, String> {
    List<SketchShare> findBySketch_IdAndRevokedAtIsNull(String sketchId);

    /** Lineage children of one share, regardless of their own revoked state -- see
     * FolderShareRepository's equivalent method and AccessControlService.revoke. */
    List<SketchShare> findByDerivedFromShare_Id(String shareId);

    /** "Shared with me" listing -- see FolderShareRepository's equivalent methods. */
    List<SketchShare> findBySharedWithUser_IdAndRevokedAtIsNull(String userId);

    List<SketchShare> findBySharedWithOrg_IdInAndRevokedAtIsNull(Collection<String> orgIds);

    /** The (at most one, in practice) currently-active share(s) on this sketch naming
     * this exact user -- see FolderShareRepository's equivalent and
     * AccessControlService.grantSketchAccess. */
    List<SketchShare> findBySketch_IdAndSharedWithUser_IdAndRevokedAtIsNull(String sketchId, String userId);

    List<SketchShare> findBySketch_IdAndSharedWithOrg_IdAndRevokedAtIsNull(String sketchId, String orgId);
}
