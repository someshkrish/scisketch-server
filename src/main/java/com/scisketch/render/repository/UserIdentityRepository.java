package com.scisketch.render.repository;

import com.scisketch.render.modal.AuthProvider;
import com.scisketch.render.modal.UserIdentity;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserIdentityRepository extends JpaRepository<UserIdentity, String> {
    Optional<UserIdentity> findByProviderAndProviderUserId(AuthProvider provider, String providerUserId);
    List<UserIdentity> findByUserOrderByCreatedAtAsc(Users user);
}
