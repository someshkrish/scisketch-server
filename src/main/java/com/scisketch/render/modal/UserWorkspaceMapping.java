package com.scisketch.render.modal;

import jakarta.persistence.*;

import java.io.Serializable;
import java.util.Objects;

@Entity
@Table(name="user_workspace_mapping")
public class UserWorkspaceMapping {
    @EmbeddedId
    private UserWorkspaceID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId") // maps to userId in UserRoleId
    @JoinColumn(name = "user_id")
    private Users user;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("workspaceId") // maps to roleId in UserRoleId
    @JoinColumn(name = "workspace_id")
    private Workspaces workspace;

    @Embeddable
    public static class UserWorkspaceID implements Serializable {
        private String userId;
        private String workspaceId;

        public UserWorkspaceID() {
        }

        public UserWorkspaceID(String userId, String workspaceId) {
            this.userId = userId;
            this.workspaceId = workspaceId;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof UserWorkspaceID that)) return false;
            return Objects.equals(userId, that.userId) && Objects.equals(workspaceId, that.workspaceId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, workspaceId);
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public String getWorkspaceId() {
            return workspaceId;
        }

        public void setWorkspaceId(String workspaceId) {
            this.workspaceId = workspaceId;
        }
    }
}
