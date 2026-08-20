package com.scisketch.render.repository;

import com.scisketch.render.modal.Users;
import com.scisketch.render.modal.UserRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UsersRepository extends JpaRepository<Users, String> {
    Optional<Users> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
    long countByRole(UserRole role);
    
    @org.springframework.data.jpa.repository.Query("SELECT u FROM Users u")
    org.springframework.data.domain.Page<Users> findAllCreators(org.springframework.data.domain.Pageable pageable);

    @org.springframework.data.jpa.repository.Query("SELECT u FROM Users u WHERE LOWER(u.displayName) LIKE LOWER(CONCAT('%', :search, '%'))")
    org.springframework.data.domain.Page<Users> findCreatorsBySearch(@org.springframework.data.repository.query.Param("search") String search, org.springframework.data.domain.Pageable pageable);
}
