package com.devpulse.backend.defect.repository;

import com.devpulse.backend.defect.entity.DefectLabelAssignment;
import com.devpulse.backend.defect.entity.DefectLabelAssignmentId;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link DefectLabelAssignment}.
 */
public interface DefectLabelAssignmentRepository
        extends JpaRepository<DefectLabelAssignment, DefectLabelAssignmentId> {

    @EntityGraph(attributePaths = {"label"})
    List<DefectLabelAssignment> findByIdDefectId(UUID defectId);

    @EntityGraph(attributePaths = {"label"})
    List<DefectLabelAssignment> findByIdDefectIdIn(Collection<UUID> defectIds);

    void deleteByIdDefectId(UUID defectId);
}
