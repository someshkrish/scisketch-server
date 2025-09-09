package com.scisketch.render.modal;

import jakarta.persistence.*;

import java.util.List;

@Entity
public class Organizations {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "organization_seq")
    @SequenceGenerator(name = "organization_seq", sequenceName = "organization_sequence", allocationSize = 1)
    @Column(name="org_id")
    private Long orgId;
    @Column(name="user_name")
    private String uname;
    @Column(name="email_id")
    private String emailId;
    @Column(name="created_at")
    private Long createdAt;
    @OneToMany(mappedBy = "orgId", cascade = CascadeType.ALL)
    List<DataSpaceRanges> dataSpaces;

    public Organizations(Long orgId, String uname, String emailId, Long createdAt) {
        this.orgId = orgId;
        this.uname = uname;
        this.emailId = emailId;
        this.createdAt = createdAt;
    }

    public Organizations() {

    }

    public Long getOrgId() {
        return orgId;
    }

    public void setOrgId(Long orgId) {
        this.orgId = orgId;
    }

    public String getEmailId() {
        return emailId;
    }

    public void setEmailId(String emailId) {
        this.emailId = emailId;
    }

    public Long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Long createdAt) {
        this.createdAt = createdAt;
    }

    public String getUname() {
        return uname;
    }

    public void setUname(String uname) {
        this.uname = uname;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = System.currentTimeMillis();
    }
}
