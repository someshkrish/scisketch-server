package com.scisketch.render.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.scisketch.render.modal.Users;

public interface UsersRepository extends JpaRepository<Users, String> {
    Users findByUserMail(String emailId);
    boolean existsByIdAndOrgId_OrgId(String userId, String orgId);
}
