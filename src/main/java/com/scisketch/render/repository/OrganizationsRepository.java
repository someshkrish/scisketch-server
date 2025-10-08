package com.scisketch.render.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import com.scisketch.render.modal.Organizations;

public interface OrganizationsRepository extends JpaRepository<Organizations, String> {
    Organizations findByOrgId(String orgId);
}
