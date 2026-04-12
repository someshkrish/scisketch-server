package com.scisketch.render.repository;

import com.scisketch.render.modal.Illustration;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface IllustrationRepository extends JpaRepository<Illustration, String> {
    List<Illustration> findByOwnerOrderByUpdatedAtDesc(Users owner);
}
