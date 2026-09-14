package com.scisketch.render.repository;

import com.scisketch.render.modal.OrgInviteCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface OrgInviteCodeRepository extends JpaRepository<OrgInviteCode, String> {
    Optional<OrgInviteCode> findByOrg_IdAndRevokedAtIsNull(String orgId);

    Optional<OrgInviteCode> findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(String codeHash, LocalDateTime now);
}
