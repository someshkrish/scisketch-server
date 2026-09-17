package com.scisketch.render.repository;

import com.scisketch.render.modal.JoinRequestStatus;
import com.scisketch.render.modal.OrgJoinRequest;
import com.scisketch.render.modal.Users;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrgJoinRequestRepository extends JpaRepository<OrgJoinRequest, String> {
    boolean existsByOrg_IdAndRequestingUser_IdAndStatus(String orgId, String requestingUserId, JoinRequestStatus status);

    List<OrgJoinRequest> findByOrg_IdAndStatus(String orgId, JoinRequestStatus status);

    Optional<OrgJoinRequest> findByIdAndOrg_Id(String id, String orgId);

    /** How many times a code has been redeemed in a given status -- used both to
     * cap further submissions at the code's allocation (PENDING + APPROVED) and
     * to compute reserved seats for the License page (allocation - APPROVED). */
    long countByInviteCode_IdAndStatus(String inviteCodeId, JoinRequestStatus status);

    /** Same idea as {@link #countByInviteCode_IdAndStatus} with status=APPROVED, but
     * only counts a redemption while the membership it produced is still ACTIVE --
     * once an OWNER removes that member (or they leave), the seat they held frees
     * back to the code even though the {@link OrgJoinRequest} itself stays APPROVED
     * forever as a historical record of what was decided. {@code OrgMembership} has
     * no FK back to the request that created it, so this correlates the two by
     * (org, requestingUser) instead. Every APPROVED-seat-limit check below should
     * use this, not the raw status count, or a removed/left member's seat never
     * gets released back to their invite code. */
    @Query("SELECT COUNT(jr) FROM OrgJoinRequest jr " +
            "WHERE jr.inviteCode.id = :inviteCodeId AND jr.status = com.scisketch.render.modal.JoinRequestStatus.APPROVED " +
            "AND EXISTS (SELECT 1 FROM OrgMembership m WHERE m.org = jr.org AND m.user = jr.requestingUser " +
            "AND m.status = com.scisketch.render.modal.MembershipStatus.ACTIVE)")
    long countActiveApprovedRedemptions(@Param("inviteCodeId") String inviteCodeId);

    /** Conditional update (compare-and-swap on status) so two admins deciding the
     * same request at once can't both "win" — the loser's update affects 0 rows
     * instead of silently overwriting the first decision. {@code decider} only
     * needs to be a reference (e.g. {@code usersRepository.getReferenceById(id)}),
     * not a fully loaded entity. */
    @Modifying
    @Query("UPDATE OrgJoinRequest r SET r.status = :newStatus, r.decidedBy = :decider, r.decidedAt = :decidedAt " +
            "WHERE r.id = :id AND r.status = com.scisketch.render.modal.JoinRequestStatus.PENDING")
    int decideIfPending(@Param("id") String id, @Param("newStatus") JoinRequestStatus newStatus,
            @Param("decider") Users decider, @Param("decidedAt") LocalDateTime decidedAt);
}
