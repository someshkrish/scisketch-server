package com.scisketch.render.modal;

import org.springframework.security.access.method.P;

import com.scisketch.render.persistence.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;

@Entity
public class Password {
    @Id
    @UUID
    private String id;
    @Column(name="user_id")
    private String userId;
    @Column(name="password_hash")
    private String passwordHash;
    @Column(name="modified_at")
    private Long modifiedAt;
    
    public Password(String id, String userId, String passwordHash) {
        this.id = id;
        this.userId = userId;
        this.passwordHash = passwordHash;
    }

    public Password() {

    }

    public String getId() {
        return id;
    }
    public void setId(String id) {
        this.id = id;
    }
    public String getUserId() {
        return userId;
    }
    public void setUserId(String userId) {
        this.userId = userId;
    }
    public String getPasswordHash() {
        return passwordHash;
    }
    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }
    public Long getModifiedAt() {
        return modifiedAt;
    }
    public void setModifiedAt(Long modifiedAt) {
        this.modifiedAt = modifiedAt;
    }

    @PrePersist
    protected void onCreate() {
        this.modifiedAt = System.currentTimeMillis();
    }   
}
