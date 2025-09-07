package com.scisketch.render.modal;

import com.scisketch.render.persistence.DynamicID;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name="users")
public class Users {
    @Id
    @DynamicID
    private Long id;
    @Column(name="user_name")
    private String userName;
    @Column(name="user_mail")
    private String userMail;
    private String role;

    public Users(Long id, String userName, String userMail, String role) {
        this.id = id;
        this.userName = userName;
        this.userMail = userMail;
        this.role = role;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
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

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }
}
