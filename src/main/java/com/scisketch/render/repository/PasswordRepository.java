package com.scisketch.render.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.scisketch.render.modal.Password;

public interface PasswordRepository extends JpaRepository<Password, String> {
    Password findPasswordByUserId(String userId);
}
