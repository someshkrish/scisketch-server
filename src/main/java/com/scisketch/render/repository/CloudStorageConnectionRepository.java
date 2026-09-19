package com.scisketch.render.repository;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.CloudStorageConnection;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface CloudStorageConnectionRepository extends JpaRepository<CloudStorageConnection, String> {
    Optional<CloudStorageConnection> findByUserAndProvider(Users user, CloudProvider provider);

    List<CloudStorageConnection> findByUser(Users user);

    @Modifying
    @Query("DELETE FROM CloudStorageConnection c WHERE c.user = :user")
    void deleteByUser(Users user);
}
