package com.devpulse.backend.issue.repository;

import com.devpulse.backend.issue.entity.Issue;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Spring Data JPA repository for {@link Issue} with dynamic Specification filtering.
 */
public interface IssueRepository extends JpaRepository<Issue, UUID>, JpaSpecificationExecutor<Issue> {

    Optional<Issue> findByIdAndProjectId(UUID id, UUID projectId);

    Optional<Issue> findByProjectIdAndIssueKeyIgnoreCase(UUID projectId, String issueKey);
}
