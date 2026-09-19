package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;

/** Remembers where a given (sketch, user, provider, format) export is delivered, and the
 * delivered cloud file, so repeat exports overwrite instead of duplicating. */
@Entity
@Table(name = "cloud_export_targets",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"sketch_id", "user_id", "provider", "format"}))
public class CloudExportTarget {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sketch_id", nullable = false)
    private Sketch sketch;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    @Column(nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private CloudProvider provider;

    @Column(nullable = false, length = 10)
    private String format;

    @Column(name = "cloud_folder_id", nullable = false, length = 255)
    private String cloudFolderId;

    @Column(name = "cloud_folder_name", length = 255)
    private String cloudFolderName;

    @Column(name = "cloud_file_id", length = 255)
    private String cloudFileId;

    @Column(name = "cloud_file_name", length = 255)
    private String cloudFileName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public String getId() { return id; }

    public Sketch getSketch() { return sketch; }
    public void setSketch(Sketch sketch) { this.sketch = sketch; }

    public Users getUser() { return user; }
    public void setUser(Users user) { this.user = user; }

    public CloudProvider getProvider() { return provider; }
    public void setProvider(CloudProvider provider) { this.provider = provider; }

    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }

    public String getCloudFolderId() { return cloudFolderId; }
    public void setCloudFolderId(String cloudFolderId) { this.cloudFolderId = cloudFolderId; }

    public String getCloudFolderName() { return cloudFolderName; }
    public void setCloudFolderName(String cloudFolderName) { this.cloudFolderName = cloudFolderName; }

    public String getCloudFileId() { return cloudFileId; }
    public void setCloudFileId(String cloudFileId) { this.cloudFileId = cloudFileId; }

    public String getCloudFileName() { return cloudFileName; }
    public void setCloudFileName(String cloudFileName) { this.cloudFileName = cloudFileName; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
