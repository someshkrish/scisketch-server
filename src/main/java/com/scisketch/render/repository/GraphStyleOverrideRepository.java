package com.scisketch.render.repository;

import com.scisketch.render.modal.GraphStyleOverride;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface GraphStyleOverrideRepository extends JpaRepository<GraphStyleOverride, String> {
}
