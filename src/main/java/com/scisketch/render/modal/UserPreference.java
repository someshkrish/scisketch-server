package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One row per user who has ever set a preference -- created lazily on first save (see
 * UserPreferenceService), not at account creation. {@code userId} is the primary key
 * (a 1:1 with {@link Users} by id, not a separate generated id) since a user has at
 * most one preferences row. {@code language} is the numeric code from {@link Language},
 * not a BCP-47 string -- see that enum's docstring for why.
 */
@Entity
@Table(name = "user_preferences")
public class UserPreference {
    @Id
    @Column(name = "user_id", nullable = false, updatable = false, length = 36)
    private String userId;

    @Column(nullable = false)
    private Integer language;

    public UserPreference() {
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public Integer getLanguage() {
        return language;
    }

    public void setLanguage(Integer language) {
        this.language = language;
    }
}
