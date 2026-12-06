package com.devpulse.backend.sprint.entity;

import com.devpulse.backend.issue.entity.Issue;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * JPA entity representing the assignment of an issue to a sprint.
 */
@Entity
@Table(name = "sprint_issues")
public class SprintIssue {

    @EmbeddedId
    private SprintIssueId id;

    @MapsId("sprintId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sprint_id", nullable = false)
    private Sprint sprint;

    @MapsId("issueId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "issue_id", nullable = false)
    private Issue issue;

    @Column(name = "added_at", nullable = false, updatable = false)
    private Instant addedAt;

    protected SprintIssue() {
    }

    public SprintIssue(Sprint sprint, Issue issue) {
        this.sprint = sprint;
        this.issue = issue;
        this.id = new SprintIssueId(
                sprint != null ? sprint.getId() : null,
                issue != null ? issue.getId() : null
        );
    }

    @PrePersist
    protected void onCreate() {
        if (this.addedAt == null) {
            this.addedAt = Instant.now();
        }
    }

    public SprintIssueId getId() {
        return id;
    }

    public Sprint getSprint() {
        return sprint;
    }

    public Issue getIssue() {
        return issue;
    }

    public Instant getAddedAt() {
        return addedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SprintIssue other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
