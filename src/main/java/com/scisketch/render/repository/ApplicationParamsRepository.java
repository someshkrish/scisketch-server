package com.scisketch.render.repository;

import com.scisketch.render.modal.ApplicationParams;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ApplicationParamsRepository extends JpaRepository<ApplicationParams, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM ApplicationParams p WHERE p.paramName = :paramName")
    Optional<ApplicationParams> findByParamNameForUpdate(@Param("paramName") String paramName);
}
