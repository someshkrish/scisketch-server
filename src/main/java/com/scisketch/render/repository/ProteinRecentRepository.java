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
}
