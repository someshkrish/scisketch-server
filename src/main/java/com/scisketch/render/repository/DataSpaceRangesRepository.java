package com.scisketch.render.repository;

import com.scisketch.render.modal.DataSpaceRanges;
import com.scisketch.render.modal.Organizations;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface DataSpaceRangesRepository extends JpaRepository<DataSpaceRanges, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM DataSpaceRanges o WHERE o.orgId = :orgId AND o.active = true")
    Optional<DataSpaceRanges> findActiveRangeByOrgIdForUpdate(@Param("orgId") Organizations orgId);
}
