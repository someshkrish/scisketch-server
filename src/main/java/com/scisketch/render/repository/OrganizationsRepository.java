package com.scisketch.render.repository;

import com.scisketch.render.modal.Organizations;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrganizationsRepository extends JpaRepository<Organizations, Long>, OrganizationsRepositoryCustom {
    List<Organizations> findByUname(String uname);
    Organizations findByOrgId(Long orgId);
}
