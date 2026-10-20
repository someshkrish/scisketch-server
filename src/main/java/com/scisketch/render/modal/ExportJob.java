package com.scisketch.render.modal;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "export_jobs")
public class ExportJob {
    @Id
    @Column(nullable = false, updatable = false, length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sketch_id", nullable = false)
    private Sketch sketch;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private Users user;

    @Column(nullable = false, length = 50)
    private String status; // PENDING, RUNNING, COMPLETED, FAILED

    @Column(nullable = false, length = 10)
    private String format; // pdf, pptx

    @Column(name = "export_dpi")
    private Integer dpi;

    @Column(name = "color_space", length = 50)
    private String colorSpace;

    @Column(name = "img_format", length = 10)
    private String imgFormat;

    @Column(name = "pdf_quality")
    private Double pdfQuality;

    @Column(length = 1000)
    private String fileUrl;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "result_file_id")
    private FileAsset resultFile;

    @Column(name = "result_filename", length = 255)
    private String resultFilename;

    @Column(name = "content_type", length = 100)
    private String contentType;

    private static final int ERROR_MESSAGE_MAX = 2000;

    @Column(length = ERROR_MESSAGE_MAX)
    private String errorMessage;

    // Deliberately nullable to Hibernate: dev's ddl-auto=update cannot add a NOT NULL column to a
    // table that already has rows. Prod's V20 migration is NOT NULL DEFAULT 'DOWNLOAD'; null reads as DOWNLOAD.
    @Column(name = "destination", length = 20)
    private String destination = "DOWNLOAD";

    @Column(name = "cloud_folder_id", length = 255)
    private String cloudFolderId;

    @Column(name = "cloud_folder_name", length = 255)
    private String cloudFolderName;

    @Column(name = "external_file_url", length = 1000)
    private String externalFileUrl;

    @Column(name = "cloud_error_code", length = 50)
    private String cloudErrorCode;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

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
        if (status == null) status = "PENDING";
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    // Getters and Setters

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public Sketch getSketch() { return sketch; }
    public void setSketch(Sketch sketch) { this.sketch = sketch; }

    public Users getUser() { return user; }
    public void setUser(Users user) { this.user = user; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }

    public Integer getDpi() { return dpi; }
    public void setDpi(Integer dpi) { this.dpi = dpi; }

    public String getColorSpace() { return colorSpace; }
    public void setColorSpace(String colorSpace) { this.colorSpace = colorSpace; }

    public String getImgFormat() { return imgFormat; }
    public void setImgFormat(String imgFormat) { this.imgFormat = imgFormat; }

    public Double getPdfQuality() { return pdfQuality; }
    public void setPdfQuality(Double pdfQuality) { this.pdfQuality = pdfQuality; }

    public String getFileUrl() { return fileUrl; }
    public void setFileUrl(String fileUrl) { this.fileUrl = fileUrl; }

    public String getErrorMessage() { return errorMessage; }
    // The column is varchar(2000); an upstream error page (e.g. a proxy's HTML 502) can be far longer, and a failed save would leave the job stuck.
    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage != null && errorMessage.length() > ERROR_MESSAGE_MAX ? errorMessage.substring(0, ERROR_MESSAGE_MAX) : errorMessage;
    }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public FileAsset getResultFile() { return resultFile; }
    public void setResultFile(FileAsset resultFile) { this.resultFile = resultFile; }

    public String getResultFilename() { return resultFilename; }
    public void setResultFilename(String resultFilename) { this.resultFilename = resultFilename; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }

    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }

    public String getDestination() { return destination == null ? "DOWNLOAD" : destination; }
    public void setDestination(String destination) { this.destination = destination; }

    public boolean isCloudDestination() { return !"DOWNLOAD".equals(getDestination()); }

    public String getCloudFolderId() { return cloudFolderId; }
    public void setCloudFolderId(String cloudFolderId) { this.cloudFolderId = cloudFolderId; }

    public String getCloudFolderName() { return cloudFolderName; }
    public void setCloudFolderName(String cloudFolderName) { this.cloudFolderName = cloudFolderName; }

    public String getExternalFileUrl() { return externalFileUrl; }
    public void setExternalFileUrl(String externalFileUrl) { this.externalFileUrl = externalFileUrl; }

    public String getCloudErrorCode() { return cloudErrorCode; }
    public void setCloudErrorCode(String cloudErrorCode) { this.cloudErrorCode = cloudErrorCode; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
