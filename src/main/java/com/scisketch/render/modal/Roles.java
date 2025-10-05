package com.scisketch.render.modal;

import com.scisketch.render.persistence.UUID;
import jakarta.persistence.*;

import java.util.Set;

@Entity
@Table(name="roles")
public class Roles {
    @Id
    @UUID
    private String id;
    @Column(name="role_name")
    private String roleName;
    @OneToMany(mappedBy = "role", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<UserRole> userRoleSet;

    public Roles(String id, String roleName) {
        this.id = id;
        this.roleName = roleName;
    }

    public Roles() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getRoleName() {
        return roleName;
    }

    public void setRoleName(String roleName) {
        this.roleName = roleName;
    }
}
