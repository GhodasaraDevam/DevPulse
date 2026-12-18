package com.devpulse.backend.github.repository;

import com.devpulse.backend.github.entity.GitHubWebhookRetryHistory;
import com.devpulse.backend.github.entity.GitHubWebhookRetryOutcome;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link GitHubWebhookRetryHistory} audit records.
 */
public interface GitHubWebhookRetryHistoryRepository extends JpaRepository<GitHubWebhookRetryHistory, UUID> {

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE GitHubWebhookRetryHistory h
            SET h.outcome = :outcome,
                h.completedAt = :completedAt,
                h.outcomeError = :outcomeError
            WHERE h.delivery.id = :deliveryId
              AND h.outcome = 'QUEUED'
            """)
    int completeQueuedRetries(
            @Param("deliveryId") UUID deliveryId,
            @Param("outcome") GitHubWebhookRetryOutcome outcome,
            @Param("completedAt") Instant completedAt,
            @Param("outcomeError") String outcomeError
    );
}
