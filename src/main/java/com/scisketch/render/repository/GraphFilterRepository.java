package com.scisketch.render.repository;

import com.scisketch.render.modal.GraphFilter;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface GraphFilterRepository extends JpaRepository<GraphFilter, String> {
}
