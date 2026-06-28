package com.scisketch.render.repository;

import com.scisketch.render.modal.PublishedSketchMeta;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;

@Repository
public interface PublishedSketchMetaRepository extends JpaRepository<PublishedSketchMeta, String> {
    Optional<PublishedSketchMeta> findByPublishedSketchId(String publishedSketchId);
}
