package com.devpulse.backend.sprint.repository;

import com.devpulse.backend.sprint.entity.SprintIssue;
import com.devpulse.backend.sprint.entity.SprintIssueId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link SprintIssue}.
 */
public interface SprintIssueRepository extends JpaRepository<SprintIssue, SprintIssueId> {

    long countByIdSprintId(UUID sprintId);

    @Query("SELECT si.id.sprintId, COUNT(si) FROM SprintIssue si WHERE si.id.sprintId IN :sprintIds GROUP BY si.id.sprintId")
    List<Object[]> countBySprintIds(@Param("sprintIds") Collection<UUID> sprintIds);

    @EntityGraph(attributePaths = {"issue"})
    Page<SprintIssue> findByIdSprintId(UUID sprintId, Pageable pageable);

    Optional<SprintIssue> findByIdSprintIdAndIdIssueId(UUID sprintId, UUID issueId);

    boolean existsByIdIssueId(UUID issueId);
}
