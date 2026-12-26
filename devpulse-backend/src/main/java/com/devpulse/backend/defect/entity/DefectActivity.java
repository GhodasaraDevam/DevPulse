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
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Immutable append-only JPA entity recording every defect change and lifecycle action.
 * Backed by the PostgreSQL {@code trg_prevent_defect_activity_mutation} trigger.
 */
@Entity
@Table(name = "defect_activities")
public class DefectActivity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "defect_id", nullable = false, updatable = false)
    private Defect defect;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "actor_id", updatable = false)
    private User actor;

    @Column(name = "actor_name_snapshot", nullable = false, updatable = false, length = 150)
    private String actorNameSnapshot;

    @Column(name = "actor_role_snapshot", nullable = false, updatable = false, length = 30)
    private String actorRoleSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "activity_type", nullable = false, updatable = false, length = 50)
    private DefectActivityType activityType;

    @Column(name = "field_name", updatable = false, length = 60)
    private String fieldName;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "previous_value", updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> previousValue;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "new_value", updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> newValue;

    @Column(name = "reason", updatable = false, columnDefinition = "text")
    private String reason;

    @Column(name = "description", nullable = false, updatable = false, columnDefinition = "text")
    private String description;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> metadata;

    @Column(name = "request_id", updatable = false, length = 100)
    private String requestId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected DefectActivity() {
    }

    public DefectActivity(
            Defect defect,
            User actor,
            String actorNameSnapshot,
            String actorRoleSnapshot,
            DefectActivityType activityType,
            String fieldName,
            Map<String, Object> previousValue,
            Map<String, Object> newValue,
            String reason,
            String description,
            Map<String, Object> metadata,
            String requestId
    ) {
        this.defect = defect;
        this.actor = actor;
        this.actorNameSnapshot = actorNameSnapshot;
        this.actorRoleSnapshot = actorRoleSnapshot;
        this.activityType = activityType;
        this.fieldName = fieldName;
        this.previousValue = previousValue;
        this.newValue = newValue;
        this.reason = reason;
        this.description = description;
        this.metadata = metadata;
        this.requestId = requestId;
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

    public User getActor() {
        return actor;
    }

    public String getActorNameSnapshot() {
        return actorNameSnapshot;
    }

    public String getActorRoleSnapshot() {
        return actorRoleSnapshot;
    }

    public DefectActivityType getActivityType() {
        return activityType;
    }

    public String getFieldName() {
        return fieldName;
    }

    public Map<String, Object> getPreviousValue() {
        return previousValue;
    }

    public Map<String, Object> getNewValue() {
        return newValue;
    }

    public String getReason() {
        return reason;
    }

    public String getDescription() {
        return description;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public String getRequestId() {
        return requestId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DefectActivity other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
