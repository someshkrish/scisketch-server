package com.scisketch.render.repository;

import com.scisketch.render.modal.Dataset;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DatasetRepository extends JpaRepository<Dataset, String> {
    List<Dataset> findByOwnerOrderByCreatedAtDesc(Users owner);
    List<Dataset> findByProjectIdAndOwnerOrderByCreatedAtDesc(String projectId, Users owner);
}
