package com.devpulse.backend.issue.activity.repository;

import com.devpulse.backend.issue.activity.entity.IssueActivity;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Append-only Spring Data JPA repository for {@link IssueActivity}.
 */
public interface IssueActivityRepository
        extends JpaRepository<IssueActivity, UUID>, JpaSpecificationExecutor<IssueActivity> {

    @Override
    @EntityGraph(attributePaths = {"actor"})
    Page<IssueActivity> findAll(Specification<IssueActivity> spec, Pageable pageable);
}
