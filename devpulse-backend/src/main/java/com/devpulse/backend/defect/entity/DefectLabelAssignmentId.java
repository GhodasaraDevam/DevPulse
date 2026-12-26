package com.devpulse.backend.defect.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * Composite primary key for {@link DefectLabelAssignment}.
 */
@Embeddable
public class DefectLabelAssignmentId implements Serializable {

    @Column(name = "defect_id", nullable = false)
    private UUID defectId;

    @Column(name = "label_id", nullable = false)
    private UUID labelId;

    protected DefectLabelAssignmentId() {
    }

    public DefectLabelAssignmentId(UUID defectId, UUID labelId) {
        this.defectId = defectId;
        this.labelId = labelId;
    }

    public UUID getDefectId() {
        return defectId;
    }

    public UUID getLabelId() {
        return labelId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DefectLabelAssignmentId other)) {
            return false;
        }
        return Objects.equals(defectId, other.defectId) && Objects.equals(labelId, other.labelId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(defectId, labelId);
    }
}
