package com.scisketch.render.repository;

import com.scisketch.render.modal.UserToPublishedSketchesMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface UserToPublishedSketchesMappingRepository extends JpaRepository<UserToPublishedSketchesMapping, String> {
    List<UserToPublishedSketchesMapping> findByUserId(String userId);
    List<UserToPublishedSketchesMapping> findBySketchId(String sketchId);
    List<UserToPublishedSketchesMapping> findByPublishedSketchId(String publishedSketchId);
}
