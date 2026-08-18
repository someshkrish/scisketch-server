package com.scisketch.render.repository;

import com.scisketch.render.modal.Icon;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IconRepository extends JpaRepository<Icon, String> {
    Optional<Icon> findByFile_Id(String fileId);

    List<Icon> findAllByOrderByCreatedAtDesc();
}
