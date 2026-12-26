package com.devpulse.backend.defect.entity;

import com.devpulse.backend.issue.entity.IssueLabel;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;

/**
 * Join entity associating a {@link Defect} with a workspace-scoped {@link IssueLabel}.
 */
@Entity
@Table(name = "defect_label_assignments")
public class DefectLabelAssignment {

    @EmbeddedId
    private DefectLabelAssignmentId id;

    @MapsId("defectId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "defect_id", nullable = false)
    private Defect defect;

    @MapsId("labelId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "label_id", nullable = false)
    private IssueLabel label;

    protected DefectLabelAssignment() {
    }

    public DefectLabelAssignment(Defect defect, IssueLabel label) {
        this.defect = defect;
        this.label = label;
        this.id = new DefectLabelAssignmentId(defect.getId(), label.getId());
    }

    public DefectLabelAssignmentId getId() {
        return id;
    }

    public Defect getDefect() {
        return defect;
    }

    public IssueLabel getLabel() {
        return label;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DefectLabelAssignment other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
