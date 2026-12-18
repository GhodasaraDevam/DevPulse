package com.devpulse.backend.github.repository;

import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link GitHubWebhookDelivery} with SKIP LOCKED batch claiming
 * and claim-token ownership guards.
 */
public interface GitHubWebhookDeliveryRepository extends JpaRepository<GitHubWebhookDelivery, UUID> {

    Optional<GitHubWebhookDelivery> findByGithubDeliveryId(String githubDeliveryId);

    boolean existsByGithubDeliveryId(String githubDeliveryId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM GitHubWebhookDelivery d WHERE d.id = :id")
    Optional<GitHubWebhookDelivery> findByIdForUpdate(@Param("id") UUID id);

    @Query(value = """
            SELECT * FROM github_webhook_deliveries
            WHERE status = 'RECEIVED'
              AND next_attempt_at <= :now
            ORDER BY next_attempt_at ASC, received_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<GitHubWebhookDelivery> findEligibleForClaim(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE github_webhook_deliveries
            SET status = 'RECEIVED',
                locked_at = NULL,
                locked_by = NULL,
                claim_token = NULL,
                next_attempt_at = :now
            WHERE status = 'PROCESSING'
              AND locked_at < :staleBefore
            """, nativeQuery = true)
    int recoverAbandonedProcessing(@Param("staleBefore") Instant staleBefore, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE GitHubWebhookDelivery d
            SET d.attempts = :attempts,
                d.status = :status,
                d.nextAttemptAt = :nextAttemptAt,
                d.lastError = :lastError,
                d.lastFailedAt = :lastFailedAt,
                d.lockedAt = null,
                d.lockedBy = null,
                d.claimToken = null
            WHERE d.id = :id
              AND d.status = 'PROCESSING'
              AND d.claimToken = :claimToken
            """)
    int recordFailureIfOwned(
            @Param("id") UUID id,
            @Param("claimToken") UUID claimToken,
            @Param("attempts") int attempts,
            @Param("status") WebhookDeliveryStatus status,
            @Param("nextAttemptAt") Instant nextAttemptAt,
            @Param("lastError") String lastError,
            @Param("lastFailedAt") Instant lastFailedAt
    );

    @Query("""
            SELECT d.status, COUNT(d)
            FROM GitHubWebhookDelivery d
            WHERE d.repositoryId = :repositoryId
            GROUP BY d.status
            """)
    List<Object[]> countByStatusForRepository(@Param("repositoryId") long repositoryId);

    @Query("""
            SELECT MAX(d.receivedAt),
                   MAX(CASE WHEN d.status = com.devpulse.backend.github.entity.WebhookDeliveryStatus.PROCESSED THEN d.processedAt ELSE null END)
            FROM GitHubWebhookDelivery d
            WHERE d.repositoryId = :repositoryId
            """)
    List<Object[]> findTimestampsForRepository(@Param("repositoryId") long repositoryId);

    @Query("""
            SELECT d
            FROM GitHubWebhookDelivery d
            WHERE d.repositoryId = :repositoryId
              AND d.status = com.devpulse.backend.github.entity.WebhookDeliveryStatus.FAILED
            ORDER BY COALESCE(d.lastFailedAt, d.receivedAt) DESC, d.receivedAt DESC
            """)
    List<GitHubWebhookDelivery> findRecentFailedDeliveries(
            @Param("repositoryId") long repositoryId,
            Pageable pageable
    );
}
