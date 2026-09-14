package com.scisketch.render.service;

import com.scisketch.render.modal.JoinRequestStatus;
import com.scisketch.render.modal.MembershipRole;
import com.scisketch.render.modal.MembershipStatus;
import com.scisketch.render.modal.NotificationType;
import com.scisketch.render.modal.OrgInviteCode;
import com.scisketch.render.modal.OrgJoinRequest;
import com.scisketch.render.modal.OrgMembership;
import com.scisketch.render.modal.Organization;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.OrgInviteCodeRepository;
import com.scisketch.render.repository.OrgJoinRequestRepository;
import com.scisketch.render.repository.OrgMembershipRepository;
import com.scisketch.render.repository.UsersRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

/**
 * Org join-code invitations: an OWNER/ADMIN generates a 6-character code, shares
 * it out of band (no mail integration yet — see DOCUMENTATION.md §11), and
 * anyone who enters it files a {@link OrgJoinRequest} that any OWNER/ADMIN of
 * that org can approve or reject. The code never grants membership on its
 * own — only a decided, approved request does — which is what makes a
 * short (low-entropy relative to a real bearer token) code an acceptable
 * tradeoff here.
 *
 * <p>{@code codeEncoded} stores the raw code as base64 (round-tripped over
 * the wire and decoded client-side) so an OWNER/ADMIN can re-view a live
 * code after navigating away, not just at the instant it's generated. Base64
 * is an encoding, not encryption — it adds no confidentiality against
 * anyone with DB access, only against casually eyeballing a raw response
 * body/log line. That's an intentional, disclosed tradeoff, not an
 * oversight: it doesn't change the actual threat model, which was already
 * "this code only ever files an approval-gated request, never grants access
 * by itself" (see {@code codeHash}, still SHA-256 and still what the O(1)
 * submit-time lookup keys on).</p>
 */
@Service
public class InvitationService {

    private static final int CODE_EXPIRY_HOURS = 24;
    private static final int CODE_LENGTH = 6;
    // Uppercase alphanumeric, excluding 0/O/1/I/L -- characters people commonly
    // confuse with each other when reading a short code off a screen.
    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OrgInviteCodeRepository orgInviteCodeRepository;
    private final OrgJoinRequestRepository orgJoinRequestRepository;
    private final OrgMembershipRepository orgMembershipRepository;
    private final UsersRepository usersRepository;
    private final OrganizationService organizationService;
    private final NotificationService notificationService;

    public InvitationService(OrgInviteCodeRepository orgInviteCodeRepository,
            OrgJoinRequestRepository orgJoinRequestRepository,
            OrgMembershipRepository orgMembershipRepository,
            UsersRepository usersRepository,
            OrganizationService organizationService,
            NotificationService notificationService) {
        this.orgInviteCodeRepository = orgInviteCodeRepository;
        this.orgJoinRequestRepository = orgJoinRequestRepository;
        this.orgMembershipRepository = orgMembershipRepository;
        this.usersRepository = usersRepository;
        this.organizationService = organizationService;
        this.notificationService = notificationService;
    }

    /** Generates a fresh code, revoking whatever was active before — only one
     * live code per org at a time. {@code allocation} must be at least 1 and is
     * capped at the org's currently available seats (seatsTotal - seatsUsed;
     * the previous code's reservation is already freed by the revoke above, so
     * it isn't double-counted against the new one). Returns the raw digits;
     * only this call ever sees them, the stored row keeps only a hash. */
    @Transactional
    public GeneratedCode generateCode(String orgId, String callerId, Integer allocation) {
        OrgMembership caller = organizationService.requireManagerMembership(callerId, orgId);
        Organization org = caller.getOrg();

        orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull(orgId)
                .ifPresent(existing -> existing.setRevokedAt(LocalDateTime.now()));

        int availableSeats = organizationService.effectiveSeatsTotal(org) - (int) organizationService.seatsUsed(orgId);
        if (allocation == null || allocation < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Allocation must be at least 1");
        }
        if (availableSeats <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No seats available -- free up a seat or purchase more before inviting");
        }
        if (allocation > availableSeats) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Allocation can't exceed the " + availableSeats + " seat(s) currently available");
        }

        String rawCode = generateRandomCode();
        LocalDateTime expiresAt = LocalDateTime.now().plusHours(CODE_EXPIRY_HOURS);

        OrgInviteCode code = new OrgInviteCode();
        code.setOrg(org);
        code.setCodeHash(sha256Hex(rawCode));
        code.setCodeEncoded(Base64.getEncoder().encodeToString(rawCode.getBytes(StandardCharsets.UTF_8)));
        code.setAllocation(allocation);
        code.setCreatedBy(caller.getUser());
        code.setExpiresAt(expiresAt);
        code.setCreatedAt(LocalDateTime.now());
        orgInviteCodeRepository.save(code);

        return new GeneratedCode(rawCode, allocation, expiresAt);
    }

    private static String generateRandomCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    public record GeneratedCode(String rawCode, int allocation, LocalDateTime expiresAt) {
    }

    @Transactional
    public void revokeCode(String orgId, String callerId) {
        organizationService.requireManagerMembership(callerId, orgId);
        orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull(orgId)
                .ifPresent(code -> code.setRevokedAt(LocalDateTime.now()));
    }

    /** Status of the org's current active code, for reopening the invite modal
     * later without re-generating. {@code codeBase64} lets the client redisplay
     * the actual code (decode with atob()/Base64) -- see the class docstring for
     * why that's base64, not a real secret, and why that's an acceptable choice. */
    public ActiveCodeStatus getActiveCodeStatus(String orgId, String callerId) {
        organizationService.requireManagerMembership(callerId, orgId);
        return orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull(orgId)
                .filter(code -> code.getExpiresAt().isAfter(LocalDateTime.now()))
                .map(code -> {
                    long redeemed = orgJoinRequestRepository.countByInviteCode_IdAndStatus(code.getId(), JoinRequestStatus.PENDING)
                            + orgJoinRequestRepository.countByInviteCode_IdAndStatus(code.getId(), JoinRequestStatus.APPROVED);
                    return new ActiveCodeStatus(true, code.getAllocation(), redeemed, code.getExpiresAt(), code.getCodeEncoded());
                })
                .orElse(new ActiveCodeStatus(false, null, null, null, null));
    }

    public record ActiveCodeStatus(boolean active, Integer allocation, Long redeemed, LocalDateTime expiresAt, String codeBase64) {
    }

    /** Files a join request for whichever org the code belongs to. The caller
     * doesn't know (or need to know) the org up front — that's resolved purely
     * from the code. Fans a notification out to every OWNER/ADMIN of that org. */
    @Transactional
    public OrgJoinRequest submitCode(String requestingUserId, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invite code is required");
        }
        OrgInviteCode code = orgInviteCodeRepository
                .findByCodeHashAndRevokedAtIsNullAndExpiresAtAfter(sha256Hex(rawCode.trim().toUpperCase()), LocalDateTime.now())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invalid or expired invite code"));

        Organization org = code.getOrg();
        String orgId = org.getId();

        boolean alreadyMember = orgMembershipRepository.findByOrg_IdAndUser_Id(orgId, requestingUserId)
                .map(m -> m.getStatus() == MembershipStatus.ACTIVE)
                .orElse(false);
        if (alreadyMember) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You're already a member of this organization");
        }
        if (orgJoinRequestRepository.existsByOrg_IdAndRequestingUser_IdAndStatus(orgId, requestingUserId, JoinRequestStatus.PENDING)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You already have a pending request to join this organization");
        }

        long redemptions = orgJoinRequestRepository.countByInviteCode_IdAndStatus(code.getId(), JoinRequestStatus.PENDING)
                + orgJoinRequestRepository.countByInviteCode_IdAndStatus(code.getId(), JoinRequestStatus.APPROVED);
        if (redemptions >= code.getAllocation()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This invite code has reached its limit");
        }

        Users requestingUser = usersRepository.getReferenceById(requestingUserId);

        OrgJoinRequest request = new OrgJoinRequest();
        request.setOrg(org);
        request.setRequestingUser(requestingUser);
        request.setInviteCode(code);
        request.setStatus(JoinRequestStatus.PENDING);
        request.setCreatedAt(LocalDateTime.now());
        request = orgJoinRequestRepository.save(request);

        notifyManagers(org, requestingUser, request.getId());
        return request;
    }

    public List<OrgJoinRequest> listPendingRequests(String orgId, String callerId) {
        organizationService.requireManagerMembership(callerId, orgId);
        return orgJoinRequestRepository.findByOrg_IdAndStatus(orgId, JoinRequestStatus.PENDING);
    }

    public OrgJoinRequest getRequest(String orgId, String requestId, String callerId) {
        organizationService.requireManagerMembership(callerId, orgId);
        return orgJoinRequestRepository.findByIdAndOrg_Id(requestId, orgId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Join request not found"));
    }

    /** Seats held by the org's active invite code that haven't yet converted into
     * real ACTIVE memberships -- the code's full allocation is reserved the
     * moment it's generated (see generateCode), and each APPROVED redemption
     * shrinks the reservation by one as it becomes a real "used" seat instead.
     * 0 once the code is revoked/expired (no active code == nothing reserved). */
    public int reservedSeats(String orgId) {
        return orgInviteCodeRepository.findByOrg_IdAndRevokedAtIsNull(orgId)
                .filter(code -> code.getExpiresAt().isAfter(LocalDateTime.now()))
                .map(code -> {
                    long approved = orgJoinRequestRepository.countByInviteCode_IdAndStatus(code.getId(), JoinRequestStatus.APPROVED);
                    return Math.max(0, code.getAllocation() - (int) approved);
                })
                .orElse(0);
    }

    /** Approves or rejects a pending request. Race-safe: two admins deciding the
     * same request at once can't both succeed — the loser gets a 409, not a
     * silently overwritten decision (see {@code decideIfPending}'s compare-and-swap). */
    @Transactional
    public OrgJoinRequest decide(String orgId, String requestId, String callerId, boolean approve) {
        OrgMembership caller = organizationService.requireManagerMembership(callerId, orgId);
        OrgJoinRequest request = orgJoinRequestRepository.findByIdAndOrg_Id(requestId, orgId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Join request not found"));

        // Defensive re-check: the code's allocation already capped how many people
        // could redeem it, but approve is the one moment a seat actually gets
        // consumed for real -- refuse rather than let ACTIVE membership count run
        // past the org's total (e.g. seats purchased/downgraded since the code
        // was generated, or a code left over from before allocation existed).
        if (approve && organizationService.seatsUsed(orgId) >= organizationService.effectiveSeatsTotal(caller.getOrg())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No seats available to approve this request");
        }

        JoinRequestStatus newStatus = approve ? JoinRequestStatus.APPROVED : JoinRequestStatus.REJECTED;
        Users decider = usersRepository.getReferenceById(callerId);
        LocalDateTime decidedAt = LocalDateTime.now();
        int updated = orgJoinRequestRepository.decideIfPending(requestId, newStatus, decider, decidedAt);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This request was already decided");
        }
        // decideIfPending is a raw JPQL bulk UPDATE -- it changes the DB row directly without
        // touching this managed entity's in-memory fields, so without this the caller (and the
        // HTTP response built from it) would see the request still reporting its old PENDING
        // status even though the decision genuinely succeeded. Caught via live end-to-end
        // testing, not the unit suite -- the existing tests only asserted on side effects
        // (membership created, notifications sent), never on the returned object's own status.
        request.setStatus(newStatus);
        request.setDecidedBy(decider);
        request.setDecidedAt(decidedAt);

        if (approve) {
            OrgMembership membership = new OrgMembership();
            membership.setOrg(request.getOrg());
            membership.setUser(request.getRequestingUser());
            membership.setHomeOrg(false);
            membership.setRole(MembershipRole.MEMBER);
            membership.setStatus(MembershipStatus.ACTIVE);
            membership.setInvitedBy(decider);
            membership.setJoinedAt(LocalDateTime.now());
            orgMembershipRepository.save(membership);
        }

        notificationService.resolveByRelatedEntity("JOIN_REQUEST", requestId);
        notifyRequester(request, approve);
        return request;
    }

    private void notifyManagers(Organization org, Users requestingUser, String requestId) {
        List<OrgMembership> managers = orgMembershipRepository.findByOrg_IdAndStatus(org.getId(), MembershipStatus.ACTIVE)
                .stream()
                .filter(m -> m.getRole() == MembershipRole.OWNER || m.getRole() == MembershipRole.ADMIN)
                .toList();
        String message = requestingUser.getDisplayName() + " wants to join " + org.getName();
        for (OrgMembership manager : managers) {
            notificationService.create(manager.getUser(), NotificationType.ORG_JOIN_REQUEST, message,
                    org, "JOIN_REQUEST", requestId);
        }
    }

    private void notifyRequester(OrgJoinRequest request, boolean approved) {
        Organization org = request.getOrg();
        NotificationType type = approved ? NotificationType.ORG_JOIN_APPROVED : NotificationType.ORG_JOIN_REJECTED;
        String message = approved
                ? "Your request to join " + org.getName() + " was approved"
                : "Your request to join " + org.getName() + " was rejected";
        notificationService.create(request.getRequestingUser(), type, message, org, "JOIN_REQUEST", request.getId());
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
