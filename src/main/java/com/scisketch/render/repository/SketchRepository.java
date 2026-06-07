package com.scisketch.render.repository;

import com.scisketch.render.modal.Folder;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SketchRepository extends JpaRepository<Sketch, String> {
    List<Sketch> findByOwnerOrderByUpdatedAtDesc(Users owner);
    List<Sketch> findByFolder(Folder folder);
}
