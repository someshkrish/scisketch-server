package com.scisketch.render.repository;

import com.scisketch.render.modal.ExportJob;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Repository
public interface ExportJobRepository extends JpaRepository<ExportJob, String> {
    Optional<ExportJob> findByIdAndUser(String id, Users user);

    @Modifying
    @Transactional
    @Query("DELETE FROM ExportJob e WHERE e.sketch = :sketch")
    void deleteBySketch(Sketch sketch);
}
