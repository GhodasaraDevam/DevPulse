package com.devpulse.backend.issue.attachment.repository;

import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link StorageCleanupTask} with PostgreSQL
 * {@code FOR UPDATE SKIP LOCKED} claiming and claim-token ownership guards.
 */
public interface StorageCleanupTaskRepository extends JpaRepository<StorageCleanupTask, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM StorageCleanupTask t WHERE t.id = :id")
    Optional<StorageCleanupTask> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM StorageCleanupTask t WHERE t.id = :id AND t.workspaceId = :workspaceId")
    Optional<StorageCleanupTask> findByIdAndWorkspaceIdForUpdate(
            @Param("id") UUID id,
            @Param("workspaceId") UUID workspaceId
    );

    Page<StorageCleanupTask> findByWorkspaceIdAndStatusOrderByCreatedAtDesc(
            UUID workspaceId,
            StorageCleanupStatus status,
            Pageable pageable
    );

    long countByStatus(StorageCleanupStatus status);

    @Query("SELECT MIN(t.createdAt) FROM StorageCleanupTask t WHERE t.status = :status")
    Optional<Instant> findOldestCreatedAtByStatus(@Param("status") StorageCleanupStatus status);

    @Query("SELECT t.storageKey FROM StorageCleanupTask t WHERE t.storageKey IN :storageKeys")
    List<String> findExistingStorageKeys(@Param("storageKeys") Collection<String> storageKeys);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            DELETE FROM storage_cleanup_tasks
            WHERE id IN (
                SELECT id FROM storage_cleanup_tasks
                WHERE status = 'COMPLETED'
                  AND completed_at IS NOT NULL
                  AND completed_at < :cutoff
                ORDER BY completed_at ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
            )
            """, nativeQuery = true)
    int deleteExpiredCompletedBatch(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            DELETE FROM storage_cleanup_tasks
            WHERE id IN (
                SELECT id FROM storage_cleanup_tasks
                WHERE status = 'FAILED'
                  AND created_at < :cutoff
                ORDER BY created_at ASC
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
            )
            """, nativeQuery = true)
    int deleteExpiredFailedBatch(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);

    @Query(value = """
            SELECT * FROM storage_cleanup_tasks
            WHERE status = 'PENDING'
              AND next_attempt_at <= :now
            ORDER BY next_attempt_at ASC, created_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<StorageCleanupTask> findEligibleForClaim(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE storage_cleanup_tasks
            SET status = 'PENDING',
                locked_at = NULL,
                locked_by = NULL,
                claim_token = NULL,
                next_attempt_at = :now
            WHERE status = 'PROCESSING'
              AND locked_at < :staleBefore
            """, nativeQuery = true)
    int recoverAbandonedProcessing(@Param("staleBefore") Instant staleBefore, @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO storage_cleanup_tasks (
                id, workspace_id, project_id, storage_key,
                status, attempts, next_attempt_at, created_at
            )
            VALUES (
                gen_random_uuid(), :workspaceId, :projectId, :storageKey,
                'PENDING', 0, :now, :now
            )
            ON CONFLICT (storage_key) DO NOTHING
            """, nativeQuery = true)
    int insertIgnoreConflict(
            @Param("workspaceId") UUID workspaceId,
            @Param("projectId") UUID projectId,
            @Param("storageKey") String storageKey,
            @Param("now") Instant now
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE StorageCleanupTask t
            SET t.status = 'COMPLETED',
                t.completedAt = :completedAt,
                t.lockedAt = null,
                t.lockedBy = null,
                t.claimToken = null,
                t.lastError = null
            WHERE t.id = :id
              AND t.status = 'PROCESSING'
              AND t.claimToken = :claimToken
            """)
    int markCompletedIfOwned(
            @Param("id") UUID id,
            @Param("claimToken") UUID claimToken,
            @Param("completedAt") Instant completedAt
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE StorageCleanupTask t
            SET t.attempts = :attempts,
                t.status = :status,
                t.nextAttemptAt = :nextAttemptAt,
                t.lastError = :lastError,
                t.lockedAt = null,
                t.lockedBy = null,
                t.claimToken = null
            WHERE t.id = :id
              AND t.status = 'PROCESSING'
              AND t.claimToken = :claimToken
            """)
    int recordFailureIfOwned(
            @Param("id") UUID id,
            @Param("claimToken") UUID claimToken,
            @Param("attempts") int attempts,
            @Param("status") StorageCleanupStatus status,
            @Param("nextAttemptAt") Instant nextAttemptAt,
            @Param("lastError") String lastError
    );
}
