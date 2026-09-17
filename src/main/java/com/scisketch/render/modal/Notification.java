package com.scisketch.render.modal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One notification in one user's inbox. {@code type} (see {@link NotificationType})
 * selects the client's i18n key one-for-one (NotificationBell.jsx's
 * NOTIFICATION_KEY_BY_TYPE) — the row itself carries no display text, only
 * {@code params}, the small set of values that key's translation interpolates
 * (e.g. {@code requesterName}, {@code orgName}). Params are snapshotted at creation
 * time rather than re-derived from live relations, so a notification's meaning stays
 * frozen even if the org/requester is later renamed or removed — the same
 * self-contained guarantee the old fully-rendered {@code message} column gave.
 * {@code relatedEntityType}/{@code relatedEntityId} are deliberately generic (a type
 * tag + a bare id, no FK) rather than a stored page route — the client owns mapping
 * {@code type} to a page, so a frontend route rename never orphans historical
 * notifications.
 *
 * <p>{@code readAt} and {@code resolvedAt} are independent: read means "the
 * recipient has seen it" (set in bulk when they open the panel); resolved
 * means "the thing it's about is done" (set when a join request is actually
 * decided, on every notification that fanned out from it — regardless of
 * whether that particular recipient ever read theirs).</p>
 */
@Entity
@Table(name = "notifications")
public class Notification {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recipient_user_id", nullable = false)
    private Users recipient;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private NotificationType type;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String params;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "related_org_id")
    private Organization relatedOrg;

    @Column(name = "related_entity_type", length = 30)
    private String relatedEntityType;

    @Column(name = "related_entity_id", length = 36)
    private String relatedEntityId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "read_at")
    private LocalDateTime readAt;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    public Notification() {
    }

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Users getRecipient() {
        return recipient;
    }

    public void setRecipient(Users recipient) {
        this.recipient = recipient;
    }

    public NotificationType getType() {
        return type;
    }

    public void setType(NotificationType type) {
        this.type = type;
    }

    private static final ObjectMapper PARAMS_MAPPER = new ObjectMapper();

    public String getParams() {
        return params;
    }

    public void setParams(String params) {
        this.params = params;
    }

    /** Decodes {@link #params} for the client DTO; an unreadable or missing value
     * degrades to an empty map (an interpolation miss just leaves the literal
     * {@code {{token}}} in the rendered string) rather than failing the whole feed. */
    public Map<String, String> getParamsMap() {
        if (params == null || params.isBlank()) return Collections.emptyMap();
        try {
            return PARAMS_MAPPER.readValue(params, new TypeReference<LinkedHashMap<String, String>>() {
            });
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    public void setParamsMap(Map<String, String> paramsMap) {
        try {
            this.params = PARAMS_MAPPER.writeValueAsString(paramsMap == null ? Collections.emptyMap() : paramsMap);
        } catch (Exception e) {
            this.params = "{}";
        }
    }

    public Organization getRelatedOrg() {
        return relatedOrg;
    }

    public void setRelatedOrg(Organization relatedOrg) {
        this.relatedOrg = relatedOrg;
    }

    public String getRelatedEntityType() {
        return relatedEntityType;
    }

    public void setRelatedEntityType(String relatedEntityType) {
        this.relatedEntityType = relatedEntityType;
    }

    public String getRelatedEntityId() {
        return relatedEntityId;
    }

    public void setRelatedEntityId(String relatedEntityId) {
        this.relatedEntityId = relatedEntityId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getReadAt() {
        return readAt;
    }

    public void setReadAt(LocalDateTime readAt) {
        this.readAt = readAt;
    }

    public LocalDateTime getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(LocalDateTime resolvedAt) {
        this.resolvedAt = resolvedAt;
    }
}
