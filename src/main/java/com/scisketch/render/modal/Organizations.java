package com.scisketch.render.modal;

import com.scisketch.render.persistence.UUID;
import jakarta.persistence.*;

import java.util.List;

@Entity
public class Organizations {
    @Id
    @UUID
    @Column(name="org_id")
    private String orgId;
    @Column(name="org_name")
    private String orgName;
    @Column(name="created_at")
    private Long createdAt;
    @OneToMany(mappedBy = "orgId", cascade = CascadeType.ALL)
    List<Workspaces> workspaces;
    @OneToMany(mappedBy = "orgId")
    List<Users> users;

    public Organizations(String orgId, String orgName, Long createdAt) {
        this.orgId = orgId;
        this.orgName = orgName;
        this.createdAt = createdAt;
    }

    public Organizations() {

    }

    public String getOrgId() {
        return orgId;
    }

    public void setOrgId(String orgId) {
        this.orgId = orgId;
    }

    public Long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Long createdAt) {
        this.createdAt = createdAt;
    }

    public String getOrgName() {
        return orgName;
    }

    public void setOrgName(String orgname) {
        this.orgName = orgname;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = System.currentTimeMillis();
    }
}
