package com.scisketch.render.repository;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ExportJobRepository extends JpaRepository<ExportJob, String> {
    Optional<ExportJob> findByIdAndUser(String id, Users user);
}
