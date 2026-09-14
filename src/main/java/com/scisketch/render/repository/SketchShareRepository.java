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
}
