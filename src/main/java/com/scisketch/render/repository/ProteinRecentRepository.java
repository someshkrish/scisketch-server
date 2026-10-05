package com.scisketch.render.repository;

import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.modal.Users;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.scisketch.render.modal.SourceType;

@Repository
public interface ProteinRecentRepository extends JpaRepository<ProteinRecent, String> {
    Page<ProteinRecent> findByUserOrderByCreatedAtDesc(Users user, Pageable pageable);

    Page<ProteinRecent> findByUserAndSourceTypeOrderByCreatedAtDesc(Users user, SourceType sourceType,
            Pageable pageable);

    /** Scoped to the active workspace -- see SketchController.listSketches' matching comment. */
    Page<ProteinRecent> findByUserAndOrg_IdOrderByCreatedAtDesc(Users user, String orgId, Pageable pageable);

    Page<ProteinRecent> findByUserAndOrg_IdAndSourceTypeOrderByCreatedAtDesc(Users user, String orgId,
            SourceType sourceType, Pageable pageable);

    /** The saved structure whose (cropped) picture is this file, if it belongs to the user -- how a placed protein is traced back to its style. */
    java.util.Optional<ProteinRecent> findFirstByOriginalImageFile_IdAndUser_Id(String fileId, String userId);
}
