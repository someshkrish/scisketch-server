package com.scisketch.render.repository;

import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.OrgMembership;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OrgMembershipRepository extends JpaRepository<OrgMembership, String> {
    boolean existsByOrg_IdAndUser_IdAndStatus(String orgId, String userId, MembershipStatus status);

    Optional<OrgMembership> findByOrg_IdAndUser_Id(String orgId, String userId);

    List<OrgMembership> findByUser_IdAndStatus(String userId, MembershipStatus status);

    long countByOrg_IdAndStatus(String orgId, MembershipStatus status);

    List<OrgMembership> findByOrg_IdAndStatus(String orgId, MembershipStatus status);

    /** Paginated variant for member-list UIs — the unpaged one above is for
     * callers that genuinely need every member (storage aggregation, staff list). */
    Page<OrgMembership> findByOrg_IdAndStatus(String orgId, MembershipStatus status, Pageable pageable);

    /** Backs the share dialog's member picker (see {@code OrganizationService.searchActiveMembers},
     * which builds -- and LIKE-escapes -- {@code pattern} before calling this). {@code pattern}
     * is null for "no search term yet", in which case every active member (minus the caller)
     * comes back alphabetically -- the {@code :pattern IS NULL OR ...} clause is the standard
     * JPQL idiom for an optional filter. The {@code Pageable} passed in must not carry its own
     * {@code Sort} -- this query's own {@code ORDER BY} is the only ordering in effect. */
    @Query("SELECT m FROM OrgMembership m " +
            "WHERE m.org.id = :orgId " +
            "AND m.status = com.scisketch.render.modal.MembershipStatus.ACTIVE " +
            "AND m.user.id <> :excludeUserId " +
            "AND (:pattern IS NULL OR LOWER(m.user.displayName) LIKE :pattern ESCAPE '\\' OR LOWER(m.user.email) LIKE :pattern ESCAPE '\\') " +
            "ORDER BY m.user.displayName ASC")
    Page<OrgMembership> searchActiveMembers(@Param("orgId") String orgId, @Param("excludeUserId") String excludeUserId,
            @Param("pattern") String pattern, Pageable pageable);
}
