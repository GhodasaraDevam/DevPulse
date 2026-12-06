package com.devpulse.backend.issue.entity;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;

/**
 * JPA entity representing the assignment of a label to an issue.
 */
@Entity
@Table(name = "issue_label_assignments")
public class IssueLabelAssignment {

    @EmbeddedId
    private IssueLabelAssignmentId id;

    @MapsId("issueId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "issue_id", nullable = false)
    private Issue issue;

    @MapsId("labelId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "label_id", nullable = false)
    private IssueLabel label;

    protected IssueLabelAssignment() {
    }

    public IssueLabelAssignment(Issue issue, IssueLabel label) {
        this.issue = issue;
        this.label = label;
        this.id = new IssueLabelAssignmentId(
                issue != null ? issue.getId() : null,
                label != null ? label.getId() : null
        );
    }

    public IssueLabelAssignmentId getId() {
        return id;
    }

    public Issue getIssue() {
        return issue;
    }

    public IssueLabel getLabel() {
        return label;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof IssueLabelAssignment other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
