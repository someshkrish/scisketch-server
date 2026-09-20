package com.scisketch.render.repository;

import com.scisketch.render.modal.CloudExportTarget;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface CloudExportTargetRepository extends JpaRepository<CloudExportTarget, String> {
    Optional<CloudExportTarget> findBySketchAndUserAndProviderAndFormat(
            Sketch sketch, Users user, com.scisketch.render.modal.CloudProvider provider, String format);

    List<CloudExportTarget> findBySketchAndUserAndProvider(Sketch sketch, Users user,
                                                           com.scisketch.render.modal.CloudProvider provider);

    List<CloudExportTarget> findByUserAndProvider(Users user, com.scisketch.render.modal.CloudProvider provider);

    @Modifying
    @Transactional
    @Query("DELETE FROM CloudExportTarget t WHERE t.user = :user")
    void deleteByUser(Users user);

    @Modifying
    @Transactional
    @Query("DELETE FROM CloudExportTarget t WHERE t.sketch = :sketch")
    void deleteBySketch(Sketch sketch);
}
