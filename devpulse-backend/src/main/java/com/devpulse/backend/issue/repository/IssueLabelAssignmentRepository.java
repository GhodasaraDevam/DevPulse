package com.devpulse.backend.issue.repository;

import com.devpulse.backend.issue.entity.IssueLabelAssignment;
import com.devpulse.backend.issue.entity.IssueLabelAssignmentId;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link IssueLabelAssignment}.
 */
public interface IssueLabelAssignmentRepository extends JpaRepository<IssueLabelAssignment, IssueLabelAssignmentId> {

    @EntityGraph(attributePaths = {"label"})
    List<IssueLabelAssignment> findByIdIssueId(UUID issueId);

    @EntityGraph(attributePaths = {"label"})
    List<IssueLabelAssignment> findByIdIssueIdIn(Collection<UUID> issueIds);

    void deleteByIdIssueId(UUID issueId);
}
