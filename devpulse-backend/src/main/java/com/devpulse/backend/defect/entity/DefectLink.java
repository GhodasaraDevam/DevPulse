package com.devpulse.backend.defect.entity;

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
 * JPA entity representing a directional relationship between two defects.
 */
@Entity
@Table(name = "defect_links")
public class DefectLink {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_defect_id", nullable = false, updatable = false)
    private Defect sourceDefect;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "target_defect_id", nullable = false, updatable = false)
    private Defect targetDefect;

    @Enumerated(EnumType.STRING)
    @Column(name = "link_type", nullable = false, updatable = false, length = 30)
    private DefectLinkType linkType;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private User createdBy;

    @Column(name = "created_by_name_snapshot", nullable = false, updatable = false, length = 150)
    private String createdByNameSnapshot;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DefectLink() {
    }

    public DefectLink(
            Defect sourceDefect,
            Defect targetDefect,
            DefectLinkType linkType,
            User createdBy,
            String createdByNameSnapshot
    ) {
        this.sourceDefect = sourceDefect;
        this.targetDefect = targetDefect;
        this.linkType = linkType;
        this.createdBy = createdBy;
        this.createdByNameSnapshot = createdByNameSnapshot;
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

    public Defect getSourceDefect() {
        return sourceDefect;
    }

    public Defect getTargetDefect() {
        return targetDefect;
    }

    public DefectLinkType getLinkType() {
        return linkType;
    }

    public User getCreatedBy() {
        return createdBy;
    }

    public String getCreatedByNameSnapshot() {
        return createdByNameSnapshot;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DefectLink other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
