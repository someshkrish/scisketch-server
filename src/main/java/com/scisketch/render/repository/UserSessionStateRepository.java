package com.scisketch.render.repository;

import com.scisketch.render.modal.UserSessionState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface UserSessionStateRepository extends JpaRepository<UserSessionState, String> {
}
