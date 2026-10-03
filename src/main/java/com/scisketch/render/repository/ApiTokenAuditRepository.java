package com.scisketch.render.repository;

import com.scisketch.render.modal.ApiTokenAudit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ApiTokenAuditRepository extends JpaRepository<ApiTokenAudit, Long> {
    List<ApiTokenAudit> findByTokenIdOrderByOccurredAtDesc(String tokenId, Pageable pageable);

    void deleteByOccurredAtBefore(LocalDateTime cutoff);
}
