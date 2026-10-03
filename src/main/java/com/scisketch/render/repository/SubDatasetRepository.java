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

    /** Same as {@link DatasetRepository#findProjectIdsByFileId} for a sub-dataset's (filtered rows) file -- what a
     * graph is drawn from, so a viewer of a shared graph can read the data the graph is made of. */
    @org.springframework.data.jpa.repository.Query("SELECT d.projectId FROM SubDataset sd JOIN sd.dataset d WHERE sd.file.id = :fileId AND d.projectId IS NOT NULL")
    List<String> findProjectIdsByFileId(@org.springframework.data.repository.query.Param("fileId") String fileId,
                                        org.springframework.data.domain.Pageable pageable);
}
