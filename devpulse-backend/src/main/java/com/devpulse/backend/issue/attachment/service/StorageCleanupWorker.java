package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.attachment.config.StorageCleanupProperties;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PostgreSQL-backed background worker for durable asynchronous deletion of orphaned
 * object-storage attachments after project deletion.
 *
 * <p>Uses {@code FOR UPDATE SKIP LOCKED} batch claiming, per-claim {@code claimToken}
 * ownership guards, and short transactions so no database transaction is held open
 * during MinIO network calls.
 */
@Component
public class StorageCleanupWorker {

    private static final Logger log = LoggerFactory.getLogger(StorageCleanupWorker.class);
    private static final int MAX_ERROR_LENGTH = 2000;

    private final StorageCleanupTaskRepository taskRepository;
    private final AttachmentStorageService storageService;
    private final StorageCleanupProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final StorageCleanupMetrics metrics;
    private volatile boolean shuttingDown = false;

    public StorageCleanupWorker(
            StorageCleanupTaskRepository taskRepository,
            AttachmentStorageService storageService,
            StorageCleanupProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this(taskRepository, storageService, properties, transactionManager, null);
    }

    @Autowired
    public StorageCleanupWorker(
            StorageCleanupTaskRepository taskRepository,
            AttachmentStorageService storageService,
            StorageCleanupProperties properties,
            PlatformTransactionManager transactionManager,
            StorageCleanupMetrics metrics
    ) {
        this.taskRepository = taskRepository;
        this.storageService = storageService;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.metrics = metrics;
    }

    @PreDestroy
    void onShutdown() {
        this.shuttingDown = true;
    }

    @Scheduled(fixedDelayString = "${app.storage.cleanup.poll-interval-ms:5000}")
    public void scheduledCleanup() {
        if (!properties.isEnabled() || shuttingDown) {
            return;
        }
        processNextBatch();
    }

    @Scheduled(fixedDelayString = "${app.storage.cleanup.recovery-interval-ms:30000}")
    public void scheduledRecovery() {
        if (!properties.isEnabled() || shuttingDown) {
            return;
        }
        recoverAbandonedProcessingTasks();
    }

    public int processNextBatch() {
        if (shuttingDown) {
            return 0;
        }
        List<StorageCleanupTask> claimed = claimNextBatch(properties.getInstanceId());
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }

        int completedCount = 0;
        for (StorageCleanupTask task : claimed) {
            if (shuttingDown) {
                break;
            }
            if (processClaimedTask(task)) {
                completedCount++;
            }
        }
        return completedCount;
    }

    public int recoverAbandonedProcessingTasks() {
        Instant now = Instant.now();
        Instant staleBefore = now.minusSeconds(properties.getLockTimeoutSeconds());
        Integer recovered = transactionTemplate.execute(status ->
                taskRepository.recoverAbandonedProcessing(staleBefore, now)
        );
        int count = recovered != null ? recovered : 0;
        if (count > 0) {
            log.warn("Recovered {} abandoned PROCESSING storage cleanup task(s)", count);
        }
        return count;
    }

    public List<StorageCleanupTask> claimNextBatch(String lockOwner) {
        List<StorageCleanupTask> claimed = transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            List<StorageCleanupTask> eligible =
                    taskRepository.findEligibleForClaim(now, properties.getBatchSize());
            for (StorageCleanupTask task : eligible) {
                task.setStatus(StorageCleanupStatus.PROCESSING);
                task.setLockedAt(now);
                task.setLockedBy(lockOwner);
                task.setClaimToken(UUID.randomUUID());
            }
            if (!eligible.isEmpty()) {
                taskRepository.saveAllAndFlush(eligible);
            }
            return eligible;
        });
        return claimed != null ? claimed : Collections.emptyList();
    }

    public boolean processClaimedTask(StorageCleanupTask task) {
        UUID taskId = task.getId();
        UUID claimToken = task.getClaimToken();
        if (taskId == null || claimToken == null) {
            return false;
        }

        long startNanos = System.nanoTime();
        try {
            storageService.delete(task.getStorageKey());
        } catch (IssueAttachmentNotFoundException ignored) {
            // Missing object in storage is treated as idempotent cleanup success.
        } catch (RuntimeException ex) {
            if (metrics != null) {
                metrics.recordCleanupDuration(System.nanoTime() - startNanos);
            }
            recordFailureAndScheduleRetry(taskId, claimToken, ex);
            return false;
        }
        if (metrics != null) {
            metrics.recordCleanupDuration(System.nanoTime() - startNanos);
        }

        Integer updated = transactionTemplate.execute(status ->
                taskRepository.markCompletedIfOwned(taskId, claimToken, Instant.now())
        );
        if (updated == null || updated == 0) {
            log.warn("Skipping stale completion for storage cleanup taskId={} claimToken={}", taskId, claimToken);
            return false;
        }
        if (metrics != null) {
            metrics.recordCleanupSuccess();
        }
        return true;
    }

    public int recordFailureAndScheduleRetry(UUID taskId, UUID claimToken, RuntimeException ex) {
        if (claimToken == null) {
            return 0;
        }
        String rawError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        String sanitized = sanitizeError(rawError);

        Integer updated = transactionTemplate.execute(status -> {
            StorageCleanupTask current = taskRepository.findByIdForUpdate(taskId).orElse(null);
            if (current == null
                    || current.getStatus() != StorageCleanupStatus.PROCESSING
                    || !claimToken.equals(current.getClaimToken())) {
                log.warn("Skipping stale failure update for storage cleanup taskId={} claimToken={}", taskId, claimToken);
                return 0;
            }

            int nextAttempts = current.getAttempts() + 1;
            StorageCleanupStatus nextStatus;
            Instant nextAttemptAt;
            if (nextAttempts >= properties.getMaxAttempts()) {
                nextStatus = StorageCleanupStatus.FAILED;
                nextAttemptAt = current.getNextAttemptAt();
                log.error(
                        "Storage cleanup task {} permanently FAILED after {} attempts for storageKey='{}': {}",
                        taskId,
                        nextAttempts,
                        current.getStorageKey(),
                        sanitized
                );
            } else {
                nextStatus = StorageCleanupStatus.PENDING;
                long backoffSeconds = calculateBackoffSeconds(nextAttempts);
                nextAttemptAt = Instant.now().plusSeconds(backoffSeconds);
                log.warn(
                        "Storage cleanup task {} failed (attempt {}/{}); retrying at {} for storageKey='{}': {}",
                        taskId,
                        nextAttempts,
                        properties.getMaxAttempts(),
                        nextAttemptAt,
                        current.getStorageKey(),
                        sanitized
                );
            }

            int result = taskRepository.recordFailureIfOwned(
                    taskId,
                    claimToken,
                    nextAttempts,
                    nextStatus,
                    nextAttemptAt,
                    sanitized
            );
            if (result > 0 && metrics != null) {
                if (nextStatus == StorageCleanupStatus.FAILED) {
                    metrics.recordTerminalFailure();
                } else {
                    metrics.recordRetry("worker");
                }
            }
            return result;
        });
        return updated != null ? updated : 0;
    }

    private long calculateBackoffSeconds(int attempt) {
        long multiplier = 1L << Math.min(attempt - 1, 20);
        long delay = properties.getInitialBackoffSeconds() * multiplier;
        return Math.min(delay, properties.getMaxBackoffSeconds());
    }

    private String sanitizeError(String error) {
        if (error == null || error.isBlank()) {
            return "Unknown storage cleanup failure";
        }
        String singleLine = error.replaceAll("[\\r\\n]+", " ").trim();
        return singleLine.length() > MAX_ERROR_LENGTH ? singleLine.substring(0, MAX_ERROR_LENGTH) : singleLine;
    }
}
