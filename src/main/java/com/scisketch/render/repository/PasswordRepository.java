package com.scisketch.render.repository;

import com.scisketch.render.modal.Password;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PasswordRepository extends JpaRepository<Password, String> {
}
