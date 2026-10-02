package com.scisketch.render.modal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "protein_recent")
public class ProteinRecent {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @Column(name = "pdb_id", nullable = false)
    private String pdbId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "original_image_file_id", nullable = false)
    private FileAsset originalImageFile;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "thumbnail_file_id")
    private FileAsset thumbnailFile;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "icon_file_id")
    private FileAsset iconFile;

    @Column(length = 500)
    private String title;

    @Column(name = "pdb_description", length = 2000)
    private String pdbDescription;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false)
    private SourceType sourceType;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pdb_file_file_id")
    private FileAsset pdbFile;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ProcessingStatus status;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    /** Which workspace this render was created in -- see Sketch.org's doc. */
    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "org_id")
    private Organization org;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "style_metadata", length = 2000)
    private String styleMetadata;

    @PrePersist
    protected void onCreate() {
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
        }
        createdAt = LocalDateTime.now();
        if (status == null) {
            status = ProcessingStatus.PENDING;
        }
        if (sourceType == null) {
            sourceType = SourceType.PDB_SEARCH;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getPdbId() {
        return pdbId;
    }

    public void setPdbId(String pdbId) {
        this.pdbId = pdbId;
    }

    public FileAsset getOriginalImageFile() {
        return originalImageFile;
    }

    public void setOriginalImageFile(FileAsset originalImageFile) {
        this.originalImageFile = originalImageFile;
    }

    public FileAsset getThumbnailFile() {
        return thumbnailFile;
    }

    public void setThumbnailFile(FileAsset thumbnailFile) {
        this.thumbnailFile = thumbnailFile;
    }

    public FileAsset getIconFile() {
        return iconFile;
    }

    public void setIconFile(FileAsset iconFile) {
        this.iconFile = iconFile;
    }

    public ProcessingStatus getStatus() {
        return status;
    }

    public void setStatus(ProcessingStatus status) {
        this.status = status;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getPdbDescription() {
        return pdbDescription;
    }

    public void setPdbDescription(String pdbDescription) {
        this.pdbDescription = pdbDescription;
    }

    public Users getUser() {
        return user;
    }

    public void setUser(Users user) {
        this.user = user;
    }

    public Organization getOrg() {
        return org;
    }

    public void setOrg(Organization org) {
        this.org = org;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getStyleMetadata() {
        return styleMetadata;
    }

    public void setStyleMetadata(String styleMetadata) {
        this.styleMetadata = styleMetadata;
    }

    public SourceType getSourceType() {
        return sourceType;
    }

    public void setSourceType(SourceType sourceType) {
        this.sourceType = sourceType;
    }

    public FileAsset getPdbFile() {
        return pdbFile;
    }

    public void setPdbFile(FileAsset pdbFile) {
        this.pdbFile = pdbFile;
    }

    // Flat fileId accessors for clients (`/api/s3/download/{fileId}`) — the
    // frontend reads these rather than digging into the nested FileAsset objects.
    public String getOriginalImageKey() {
        return originalImageFile != null ? originalImageFile.getId() : null;
    }

    public String getThumbnailKey() {
        return thumbnailFile != null ? thumbnailFile.getId() : null;
    }

    public String getIconKey() {
        return iconFile != null ? iconFile.getId() : null;
    }

    public String getPdbFileKey() {
        return pdbFile != null ? pdbFile.getId() : null;
    }
}
