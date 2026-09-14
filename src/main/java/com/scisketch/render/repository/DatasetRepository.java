package com.scisketch.render.repository;

import com.scisketch.render.modal.Dataset;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DatasetRepository extends JpaRepository<Dataset, String> {
    List<Dataset> findByOwnerOrderByCreatedAtDesc(Users owner);
    List<Dataset> findByProjectIdAndOwnerOrderByCreatedAtDesc(String projectId, Users owner);

    /** Access to the project itself is already checked (AccessControlService) before this
     * runs -- unlike the owner-filtered overload above, this returns every dataset under
     * the project regardless of which collaborator created it. */
    List<Dataset> findByProjectIdOrderByCreatedAtDesc(String projectId);
}
