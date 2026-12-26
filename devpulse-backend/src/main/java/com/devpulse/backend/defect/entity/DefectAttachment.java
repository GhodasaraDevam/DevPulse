package com.devpulse.backend.defect.entity;

import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity representing evidence attachment metadata for a defect.
 * File bytes are stored privately in object storage and reuse {@code storage_cleanup_tasks}.
 */
@Entity
@Table(name = "defect_attachments")
public class DefectAttachment {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "defect_id", nullable = false, updatable = false)
    private Defect defect;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "uploaded_by", updatable = false)
    private User uploadedBy;

    @Column(name = "uploaded_by_name_snapshot", nullable = false, updatable = false, length = 150)
    private String uploadedByNameSnapshot;

    @Column(name = "original_filename", nullable = false, updatable = false, length = 255)
    private String originalFilename;

    @Column(name = "storage_key", nullable = false, updatable = false, unique = true, length = 512)
    private String storageKey;

    @Column(name = "content_type", nullable = false, updatable = false, length = 150)
    private String contentType;

    @Column(name = "file_size", nullable = false, updatable = false)
    private long fileSize;

    @Column(name = "checksum_sha256", nullable = false, updatable = false, length = 64)
    private String checksumSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "evidence_category", nullable = false, length = 30)
    private EvidenceCategory evidenceCategory = EvidenceCategory.REPRO_EVIDENCE;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AttachmentStatus status = AttachmentStatus.ACTIVE;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private User deletedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DefectAttachment() {
    }

    public DefectAttachment(
            Defect defect,
            User uploadedBy,
            String uploadedByNameSnapshot,
            String originalFilename,
            String storageKey,
            String contentType,
            long fileSize,
            String checksumSha256,
            EvidenceCategory evidenceCategory
    ) {
        this.defect = defect;
        this.uploadedBy = uploadedBy;
        this.uploadedByNameSnapshot = uploadedByNameSnapshot;
        this.originalFilename = originalFilename;
        this.storageKey = storageKey;
        this.contentType = contentType;
        this.fileSize = fileSize;
        this.checksumSha256 = checksumSha256;
        this.evidenceCategory = evidenceCategory != null ? evidenceCategory : EvidenceCategory.REPRO_EVIDENCE;
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public Defect getDefect() {
        return defect;
    }

    public User getUploadedBy() {
        return uploadedBy;
    }

    public String getUploadedByNameSnapshot() {
        return uploadedByNameSnapshot;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public String getContentType() {
        return contentType;
    }

    public long getFileSize() {
        return fileSize;
    }

    public String getChecksumSha256() {
        return checksumSha256;
    }

    public EvidenceCategory getEvidenceCategory() {
        return evidenceCategory;
    }

    public AttachmentStatus getStatus() {
        return status;
    }

    public void setStatus(AttachmentStatus status) {
        this.status = status;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(Instant deletedAt) {
        this.deletedAt = deletedAt;
    }

    public User getDeletedBy() {
        return deletedBy;
    }

    public void setDeletedBy(User deletedBy) {
        this.deletedBy = deletedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DefectAttachment other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
