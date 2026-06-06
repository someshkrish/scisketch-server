package com.scisketch.render.repository;

import com.scisketch.render.modal.Analysis;
import com.scisketch.render.modal.Dataset;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AnalysisRepository extends JpaRepository<Analysis, String> {
    List<Analysis> findByDataset(Dataset dataset);
}
