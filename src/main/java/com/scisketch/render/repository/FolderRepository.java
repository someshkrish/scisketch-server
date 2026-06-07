package com.scisketch.render.repository;

import com.scisketch.render.modal.Folder;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FolderRepository extends JpaRepository<Folder, String> {
    List<Folder> findByOwnerOrderByUpdatedAtDesc(Users owner);
}
