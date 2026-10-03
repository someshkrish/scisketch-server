package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** One request made with an API token. Append-only; see V13__api_tokens.sql. */
@Entity
@Table(name = "api_token_audit")
public class ApiTokenAudit {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token_id", nullable = false, updatable = false, length = 36)
    private String tokenId;

    @Column(name = "user_id", nullable = false, updatable = false, length = 36)
    private String userId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private LocalDateTime occurredAt;

    @Column(nullable = false, updatable = false, length = 10)
    private String method;

    @Column(nullable = false, updatable = false, length = 255)
    private String path;

    @Column(nullable = false, updatable = false)
    private int status;

    @Column(length = 64, updatable = false)
    private String ip;

    public ApiTokenAudit() {
    }

    public ApiTokenAudit(String tokenId, String userId, String method, String path, int status, String ip) {
        this.tokenId = tokenId;
        this.userId = userId;
        this.occurredAt = LocalDateTime.now();
        this.method = method;
        this.path = path.length() > 255 ? path.substring(0, 255) : path;
        this.status = status;
        this.ip = ip;
    }

    public Long getId() { return id; }
    public String getTokenId() { return tokenId; }
    public String getUserId() { return userId; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
    public String getMethod() { return method; }
    public String getPath() { return path; }
    public int getStatus() { return status; }
    public String getIp() { return ip; }
}
