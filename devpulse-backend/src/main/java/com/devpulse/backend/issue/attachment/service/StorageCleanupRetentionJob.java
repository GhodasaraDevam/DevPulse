package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.attachment.config.StorageCleanupProperties;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled retention purge for terminal COMPLETED and FAILED storage cleanup tasks.
 * Disabled by default; uses bounded FOR UPDATE SKIP LOCKED batches so concurrent instances
 * never contend on the same rows and PENDING/PROCESSING tasks are never deleted.
 */
@Component
public class StorageCleanupRetentionJob {

    private static final Logger log = LoggerFactory.getLogger(StorageCleanupRetentionJob.class);

    private final StorageCleanupTaskRepository taskRepository;
    private final StorageCleanupProperties properties;
    private final TransactionTemplate transactionTemplate;

    public StorageCleanupRetentionJob(
            StorageCleanupTaskRepository taskRepository,
            StorageCleanupProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.taskRepository = taskRepository;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${app.storage.cleanup.retention-interval-ms:3600000}")
    public void scheduledRetention() {
        if (!properties.isRetentionEnabled()) {
            return;
        }
        purgeExpiredTasks();
    }

    public int purgeExpiredTasks() {
        Instant now = Instant.now();
        Instant completedCutoff = now.minus(properties.getCompletedRetentionDays(), ChronoUnit.DAYS);
        Instant failedCutoff = now.minus(properties.getFailedRetentionDays(), ChronoUnit.DAYS);
        int batchSize = properties.getRetentionBatchSize();

        Integer deletedCompleted = transactionTemplate.execute(status ->
                taskRepository.deleteExpiredCompletedBatch(completedCutoff, batchSize)
        );
        Integer deletedFailed = transactionTemplate.execute(status ->
                taskRepository.deleteExpiredFailedBatch(failedCutoff, batchSize)
        );

        int completedCount = deletedCompleted != null ? deletedCompleted : 0;
        int failedCount = deletedFailed != null ? deletedFailed : 0;
        if (completedCount > 0 || failedCount > 0) {
            log.info(
                    "Purged expired storage_cleanup_tasks batch: completedDeleted={}, failedDeleted={}",
                    completedCount,
                    failedCount
            );
        }
        return completedCount + failedCount;
    }
}
