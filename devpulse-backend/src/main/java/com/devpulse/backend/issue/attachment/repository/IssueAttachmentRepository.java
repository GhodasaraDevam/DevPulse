package com.devpulse.backend.issue.attachment.repository;

import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link IssueAttachment}.
 */
public interface IssueAttachmentRepository extends JpaRepository<IssueAttachment, UUID> {

    @EntityGraph(attributePaths = {"uploadedBy"})
    Page<IssueAttachment> findByIssueIdAndStatus(UUID issueId, AttachmentStatus status, Pageable pageable);

    @EntityGraph(attributePaths = {"uploadedBy"})
    Optional<IssueAttachment> findByIdAndIssueIdAndStatus(UUID id, UUID issueId, AttachmentStatus status);
}
