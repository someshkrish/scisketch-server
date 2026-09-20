package com.scisketch.render.repository;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ExportJobRepository extends JpaRepository<ExportJob, String> {
    Optional<ExportJob> findByIdAndUser(String id, Users user);

    @Modifying
    @Transactional
    @Query("DELETE FROM ExportJob e WHERE e.sketch = :sketch")
    void deleteBySketch(Sketch sketch);

    List<ExportJob> findByStatusAndResultFileIsNotNullAndCompletedAtBefore(String status, LocalDateTime cutoff);

    List<ExportJob> findByStatusAndUpdatedAtBefore(String status, LocalDateTime cutoff);

    /** Loads everything cloud delivery needs up front so it can run outside a transaction. */
    @Query("select j from ExportJob j join fetch j.user join fetch j.sketch left join fetch j.resultFile where j.id = :id")
    Optional<ExportJob> findWithAssociationsById(@Param("id") String id);
}
