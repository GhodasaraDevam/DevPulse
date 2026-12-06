package com.devpulse.backend.sprint.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * Composite primary key for {@link SprintIssue}, mapping (sprint_id, issue_id).
 */
@Embeddable
public class SprintIssueId implements Serializable {

    @Column(name = "sprint_id", nullable = false)
    private UUID sprintId;

    @Column(name = "issue_id", nullable = false)
    private UUID issueId;

    protected SprintIssueId() {
    }

    public SprintIssueId(UUID sprintId, UUID issueId) {
        this.sprintId = sprintId;
        this.issueId = issueId;
    }

    public UUID getSprintId() {
        return sprintId;
    }

    public void setSprintId(UUID sprintId) {
        this.sprintId = sprintId;
    }

    public UUID getIssueId() {
        return issueId;
    }

    public void setIssueId(UUID issueId) {
        this.issueId = issueId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SprintIssueId that)) {
            return false;
        }
        return Objects.equals(sprintId, that.sprintId)
                && Objects.equals(issueId, that.issueId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sprintId, issueId);
    }
}
