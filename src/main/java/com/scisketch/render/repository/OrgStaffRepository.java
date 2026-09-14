package com.scisketch.render.repository;

import com.scisketch.render.modal.OrgStaff;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrgStaffRepository extends JpaRepository<OrgStaff, String> {
    boolean existsByOrg_IdAndUser_Id(String orgId, String userId);

    Optional<OrgStaff> findByOrg_IdAndUser_Id(String orgId, String userId);

    long countByOrg_Id(String orgId);

    List<OrgStaff> findByOrg_Id(String orgId);
}
