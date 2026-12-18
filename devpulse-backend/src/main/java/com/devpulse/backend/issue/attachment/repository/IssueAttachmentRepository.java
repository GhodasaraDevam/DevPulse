package com.devpulse.backend.issue.attachment.repository;

import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link IssueAttachment}.
 */
public interface IssueAttachmentRepository extends JpaRepository<IssueAttachment, UUID> {

    interface WorkspaceAttachmentStorageKey {
        UUID getProjectId();

        String getStorageKey();
    }

    @EntityGraph(attributePaths = {"uploadedBy"})
    Page<IssueAttachment> findByIssueIdAndStatus(UUID issueId, AttachmentStatus status, Pageable pageable);

    @EntityGraph(attributePaths = {"uploadedBy"})
    Optional<IssueAttachment> findByIdAndIssueIdAndStatus(UUID id, UUID issueId, AttachmentStatus status);

    @Query("SELECT a.storageKey FROM IssueAttachment a WHERE a.issue.project.id = :projectId")
    List<String> findStorageKeysByProjectId(@Param("projectId") UUID projectId);

    @Query("SELECT a.storageKey FROM IssueAttachment a WHERE a.issue.id = :issueId")
    List<String> findStorageKeysByIssueId(@Param("issueId") UUID issueId);

    @Query("""
            SELECT a.issue.project.id AS projectId, a.storageKey AS storageKey
            FROM IssueAttachment a
            WHERE a.issue.project.workspace.id = :workspaceId
            """)
    List<WorkspaceAttachmentStorageKey> findStorageKeysByWorkspaceId(@Param("workspaceId") UUID workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM IssueAttachment a WHERE a.id = :id")
    Optional<IssueAttachment> findByIdForUpdate(@Param("id") UUID id);

    @Query(value = """
            SELECT id FROM issue_attachments
            WHERE status = 'PENDING_DELETION'
              AND created_at <= :cutoff
            ORDER BY created_at ASC
            LIMIT :batchSize
            """, nativeQuery = true)
    List<UUID> findStuckPendingDeletionIds(
            @Param("cutoff") Instant cutoff,
            @Param("batchSize") int batchSize
    );

    @Query("SELECT COUNT(a) FROM IssueAttachment a WHERE a.status = 'PENDING_DELETION'")
    long countPendingDeletion();

    @Query("SELECT MIN(a.createdAt) FROM IssueAttachment a WHERE a.status = 'PENDING_DELETION'")
    Optional<Instant> findOldestPendingDeletionCreatedAt();

    @Query("SELECT a.storageKey FROM IssueAttachment a WHERE a.storageKey IN :storageKeys")
    List<String> findExistingStorageKeys(@Param("storageKeys") Collection<String> storageKeys);
}
