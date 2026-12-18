package com.devpulse.backend.github.service;

import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.GitHubWebhookRetryOutcome;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.repository.GitHubWebhookRetryHistoryRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PostgreSQL-backed background worker for durable GitHub webhook processing.
 *
 * <p>State transitions:
 * <ul>
 *   <li>{@code RECEIVED} (eligible when {@code next_attempt_at <= now}) -> claimed via
 *       {@code FOR UPDATE SKIP LOCKED} -> {@code PROCESSING}</li>
 *   <li>{@code PROCESSING} -> business changes + {@code PROCESSED} committed atomically</li>
 *   <li>{@code PROCESSING} -> on failure, {@code attempts++}, exponential backoff -> {@code RECEIVED}
 *       (or permanent {@code FAILED} when {@code attempts >= workerMaxAttempts})</li>
 *   <li>Stale {@code PROCESSING} ({@code locked_at < now - workerLockTimeoutSeconds}) -> recovered to {@code RECEIVED}</li>
 * </ul>
 */
@Component
public class GitHubWebhookWorker {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookWorker.class);
    private static final int MAX_ERROR_LENGTH = 2000;

    private final GitHubWebhookDeliveryRepository deliveryRepository;
    private final GitHubWebhookRetryHistoryRepository retryHistoryRepository;
    private final GitHubWebhookService webhookService;
    private final GitHubProperties properties;
    private final TransactionTemplate transactionTemplate;

    public GitHubWebhookWorker(
            GitHubWebhookDeliveryRepository deliveryRepository,
            GitHubWebhookRetryHistoryRepository retryHistoryRepository,
            GitHubWebhookService webhookService,
            GitHubProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.deliveryRepository = deliveryRepository;
        this.retryHistoryRepository = retryHistoryRepository;
        this.webhookService = webhookService;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${app.github.worker-poll-interval-ms:2000}")
    public void scheduledPoll() {
        if (!properties.isWorkerEnabled()) {
            return;
        }
        processNextBatch();
    }

    @Scheduled(fixedDelayString = "${app.github.worker-recovery-interval-ms:30000}")
    public void scheduledRecovery() {
        if (!properties.isWorkerEnabled()) {
            return;
        }
        recoverAbandonedProcessingDeliveries();
    }

    public int processNextBatch() {
        List<GitHubWebhookDelivery> claimed = claimNextBatch(properties.getWorkerInstanceId());
        int processedCount = 0;
        for (GitHubWebhookDelivery delivery : claimed) {
            try {
                if (webhookService.processClaimedDelivery(delivery.getId(), delivery.getClaimToken())) {
                    processedCount++;
                }
            } catch (RuntimeException ex) {
                recordFailureAndScheduleRetry(delivery.getId(), delivery.getClaimToken(), ex);
            }
        }
        return processedCount;
    }

    public int recoverAbandonedProcessingDeliveries() {
        Instant now = Instant.now();
        Instant staleBefore = now.minusSeconds(properties.getWorkerLockTimeoutSeconds());
        Integer recovered = transactionTemplate.execute(status ->
                deliveryRepository.recoverAbandonedProcessing(staleBefore, now)
        );
        int count = recovered != null ? recovered : 0;
        if (count > 0) {
            log.warn("Recovered {} abandoned PROCESSING GitHub webhook delivery(ies)", count);
        }
        return count;
    }

    public List<GitHubWebhookDelivery> claimNextBatch(String lockOwner) {
        return transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            List<GitHubWebhookDelivery> eligible =
                    deliveryRepository.findEligibleForClaim(now, properties.getWorkerBatchSize());
            for (GitHubWebhookDelivery delivery : eligible) {
                delivery.setStatus(WebhookDeliveryStatus.PROCESSING);
                delivery.setLockedAt(now);
                delivery.setLockedBy(lockOwner);
                delivery.setClaimToken(UUID.randomUUID());
            }
            if (!eligible.isEmpty()) {
                deliveryRepository.saveAllAndFlush(eligible);
            }
            return eligible;
        });
    }

    public int recordFailureAndScheduleRetry(UUID deliveryId, UUID claimToken, RuntimeException ex) {
        if (claimToken == null) {
            return 0;
        }
        String rawError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        String sanitized = sanitizeError(rawError);
        log.warn("GitHub webhook delivery {} processing failed: {}", deliveryId, sanitized);

        Integer updated = transactionTemplate.execute(status -> {
            GitHubWebhookDelivery current = deliveryRepository.findByIdForUpdate(deliveryId).orElse(null);
            if (current == null
                    || current.getStatus() != WebhookDeliveryStatus.PROCESSING
                    || !claimToken.equals(current.getClaimToken())) {
                log.warn("Skipping stale failure update for deliveryId={} claimToken={}", deliveryId, claimToken);
                return 0;
            }

            int nextAttempts = current.getAttempts() + 1;
            WebhookDeliveryStatus nextStatus;
            Instant nextAttemptAt;
            if (nextAttempts >= properties.getWorkerMaxAttempts()) {
                nextStatus = WebhookDeliveryStatus.FAILED;
                nextAttemptAt = current.getNextAttemptAt();
            } else {
                nextStatus = WebhookDeliveryStatus.RECEIVED;
                long backoffSeconds = calculateBackoffSeconds(nextAttempts);
                nextAttemptAt = Instant.now().plusSeconds(backoffSeconds);
            }

            Instant failedAt = Instant.now();
            int rows = deliveryRepository.recordFailureIfOwned(
                    deliveryId,
                    claimToken,
                    nextAttempts,
                    nextStatus,
                    nextAttemptAt,
                    sanitized,
                    failedAt
            );
            if (rows > 0 && nextStatus == WebhookDeliveryStatus.FAILED) {
                retryHistoryRepository.completeQueuedRetries(
                        deliveryId,
                        GitHubWebhookRetryOutcome.FAILED,
                        failedAt,
                        sanitized
                );
            }
            return rows;
        });
        return updated != null ? updated : 0;
    }

    private long calculateBackoffSeconds(int attempt) {
        long multiplier = 1L << Math.min(attempt - 1, 20);
        long delay = properties.getWorkerInitialBackoffSeconds() * multiplier;
        return Math.min(delay, properties.getWorkerMaxBackoffSeconds());
    }

    private String sanitizeError(String error) {
        if (error == null || error.isBlank()) {
            return "Unknown webhook processing failure";
        }
        String singleLine = error.replaceAll("[\\r\\n]+", " ").trim();
        return singleLine.length() > MAX_ERROR_LENGTH ? singleLine.substring(0, MAX_ERROR_LENGTH) : singleLine;
    }
}
