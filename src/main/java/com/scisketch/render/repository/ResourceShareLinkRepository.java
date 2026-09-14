package com.scisketch.render.repository;

import com.scisketch.render.modal.ResourceShareLink;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ResourceShareLinkRepository extends JpaRepository<ResourceShareLink, String> {
    Optional<ResourceShareLink> findByResourceTypeAndResourceIdAndRevokedAtIsNull(String resourceType, String resourceId);

    Optional<ResourceShareLink> findByTokenAndRevokedAtIsNull(String token);
}
