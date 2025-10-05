package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.io.Serializable;
import java.util.Objects;

@Entity
@Table(name = "user_roles")
public class UserRole {

    @EmbeddedId
    private UserRoleId id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId") // maps to userId in UserRoleId
    @JoinColumn(name = "user_id")
    private Users user;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("roleId") // maps to roleId in UserRoleId
    @JoinColumn(name = "role_id")
    private Roles role;

    @Column(name="assigned_by")
    private String assignedBy;
    @Column(name="assigned_at")
    private Long assignedAt;

    @PrePersist
    protected void onCreate() {
        this.assignedAt = System.currentTimeMillis();
    }

    @Embeddable
    public static class UserRoleId implements Serializable {

        private String userId;
        private String roleId;

        public UserRoleId() {}

        public UserRoleId(String userId, String roleId) {
            this.userId = userId;
            this.roleId = roleId;
        }

        // equals() and hashCode() are required
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof UserRoleId)) return false;
            UserRoleId that = (UserRoleId) o;
            return Objects.equals(userId, that.userId) &&
                    Objects.equals(roleId, that.roleId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, roleId);
        }

        // Getters and setters
        public String getUserId() { return userId; }
        public void setUserId(String userId) { this.userId = userId; }
        public String getRoleId() { return roleId; }
        public void setRoleId(String roleId) { this.roleId = roleId; }
    }
}
