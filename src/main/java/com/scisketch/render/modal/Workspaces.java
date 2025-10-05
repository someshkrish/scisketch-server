package com.scisketch.render.modal;

import com.scisketch.render.persistence.UUID;
import jakarta.persistence.*;

import java.util.Set;

@Entity
@Table(name="workspaces")
public class Workspaces {
    @Id
    @UUID
    private String id;
    @Column(name="workspace_name")
    private String workspaceName;
    @ManyToOne
    @JoinColumn(name="org_id")
    private Organizations orgId;
    @OneToMany(mappedBy = "workspace", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<UserWorkspaceMapping> userWorkspaceMappings;

    public Workspaces(String id, String workspaceName, Organizations orgId) {
        this.id = id;
        this.workspaceName = workspaceName;
        this.orgId = orgId;
    }

    public Workspaces() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getWorkspaceName() {
        return workspaceName;
    }

    public void setWorkspaceName(String workspaceName) {
        this.workspaceName = workspaceName;
    }

    public Organizations getOrgId() {
        return orgId;
    }

    public void setOrgId(Organizations orgId) {
        this.orgId = orgId;
    }
}
