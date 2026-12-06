package com.devpulse.backend.issue.comment.repository;

import com.devpulse.backend.issue.comment.entity.IssueComment;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link IssueComment}.
 */
public interface IssueCommentRepository extends JpaRepository<IssueComment, UUID> {

    @EntityGraph(attributePaths = {"author"})
    Page<IssueComment> findByIssueId(UUID issueId, Pageable pageable);

    Optional<IssueComment> findByIdAndIssueId(UUID id, UUID issueId);
}
