package com.scisketch.render.repository;

import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ProteinRecentRepository extends JpaRepository<ProteinRecent, String> {
    List<ProteinRecent> findByUserOrderByCreatedAtDesc(Users user);
}
