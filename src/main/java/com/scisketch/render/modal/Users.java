package com.scisketch.render.modal;

import com.scisketch.render.persistence.UUID;
import jakarta.persistence.*;

import java.util.Set;

@Entity
@Table(name="users")
public class Users {
    @Id
    @UUID
    private String id;
    @Column(name="user_name")
    private String userName;
    @Column(name="user_mail", unique = true)
    private String userMail;
    @ManyToOne
    @JoinColumn(name="org_id")
    private Organizations orgId;

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<UserRole> userRoleSet;
    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<UserWorkspaceMapping> userWorkspaceMappings;

    public Users(String id, String userName, String userMail) {
        this.id = id;
        this.userName = userName;
        this.userMail = userMail;
    }

    public Users() {

    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getUserMail() {
        return userMail;
    }

    public void setUserMail(String userMail) {
        this.userMail = userMail;
    }

    public Organizations getOrgId() {
        return orgId;
    }

    public void setOrgId(Organizations orgId) {
        this.orgId = orgId;
    }
}
