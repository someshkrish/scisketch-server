package com.scisketch.render.repository;

import com.scisketch.render.modal.GraphConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface GraphConfigRepository extends JpaRepository<GraphConfig, String> {
}
