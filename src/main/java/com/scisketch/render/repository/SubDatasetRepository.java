package com.scisketch.render.repository;

import com.scisketch.render.modal.SubDataset;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SubDatasetRepository extends JpaRepository<SubDataset, String> {
    Optional<SubDataset> findByDatasetIdAndName(String datasetId, String name);
    List<SubDataset> findByDatasetId(String datasetId);
}
