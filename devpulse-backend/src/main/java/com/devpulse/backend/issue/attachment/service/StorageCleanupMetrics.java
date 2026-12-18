package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Low-cardinality Micrometer metrics for attachment storage cleanup and MinIO operations.
 * Never tags meters with high-cardinality identifiers and never lets metric errors abort cleanup.
 */
@Component
public class StorageCleanupMetrics {

    private static final Logger log = LoggerFactory.getLogger(StorageCleanupMetrics.class);

    private final MeterRegistry registry;
    private final StorageCleanupTaskRepository taskRepository;
    private final IssueAttachmentRepository attachmentRepository;

    private final Counter completedCounter;
    private final Counter failedCounter;
    private final Timer cleanupDurationTimer;
    private final Map<String, Counter> retryCounters = new ConcurrentHashMap<>();
    private final Map<String, Counter> minioErrorCounters = new ConcurrentHashMap<>();

    public StorageCleanupMetrics(
            ObjectProvider<MeterRegistry> registryProvider,
            StorageCleanupTaskRepository taskRepository,
            IssueAttachmentRepository attachmentRepository
    ) {
        this.registry = registryProvider.getIfAvailable();
        this.taskRepository = taskRepository;
        this.attachmentRepository = attachmentRepository;

        if (this.registry != null) {
            for (StorageCleanupStatus status : StorageCleanupStatus.values()) {
                Gauge.builder("devpulse.storage.cleanup.tasks", () -> countTasksByStatus(status))
                        .tag("status", status.name())
                        .description("Number of storage cleanup tasks by status")
                        .strongReference(true)
                        .register(this.registry);
            }

            Gauge.builder("devpulse.storage.cleanup.pending.oldest.age.seconds", this::oldestPendingTaskAgeSeconds)
                    .description("Age in seconds of the oldest PENDING storage cleanup task")
                    .strongReference(true)
                    .register(this.registry);

            Gauge.builder("devpulse.attachments.pending_deletion.count", this::countPendingDeletionAttachments)
                    .description("Number of attachments in PENDING_DELETION state")
                    .strongReference(true)
                    .register(this.registry);

            Gauge.builder("devpulse.attachments.pending_deletion.oldest.age.seconds", this::oldestPendingDeletionAgeSeconds)
                    .description("Age in seconds of the oldest PENDING_DELETION attachment")
                    .strongReference(true)
                    .register(this.registry);

            this.completedCounter = Counter.builder("devpulse.storage.cleanup.completed.total")
                    .description("Total storage cleanup tasks completed")
                    .register(this.registry);

            this.failedCounter = Counter.builder("devpulse.storage.cleanup.failed.total")
                    .description("Total storage cleanup tasks that reached terminal FAILED status")
                    .register(this.registry);

            this.cleanupDurationTimer = Timer.builder("devpulse.storage.cleanup.duration")
                    .description("Duration of storage cleanup task execution")
                    .register(this.registry);
        } else {
            this.completedCounter = null;
            this.failedCounter = null;
            this.cleanupDurationTimer = null;
        }
    }

    public void recordCleanupSuccess() {
        safely(() -> {
            if (completedCounter != null) {
                completedCounter.increment();
            }
        });
    }

    public void recordTerminalFailure() {
        safely(() -> {
            if (failedCounter != null) {
                failedCounter.increment();
            }
        });
    }

    public void recordRetry(String source) {
        safely(() -> {
            if (registry == null) {
                return;
            }
            String boundedSource = ("admin".equals(source) || "worker".equals(source)) ? source : "other";
            Counter counter = retryCounters.computeIfAbsent(boundedSource, s ->
                    Counter.builder("devpulse.storage.cleanup.retry.total")
                            .tag("source", s)
                            .description("Total storage cleanup retry attempts")
                            .register(registry)
            );
            counter.increment();
        });
    }

    public void recordCleanupDuration(long durationNanos) {
        safely(() -> {
            if (cleanupDurationTimer != null && durationNanos >= 0) {
                cleanupDurationTimer.record(Duration.ofNanos(durationNanos));
            }
        });
    }

    public void recordMinioError(String operation) {
        safely(() -> {
            if (registry == null) {
                return;
            }
            String boundedOp = switch (operation) {
                case "store", "download", "delete", "exists", "list" -> operation;
                default -> "other";
            };
            Counter counter = minioErrorCounters.computeIfAbsent(boundedOp, op ->
                    Counter.builder("devpulse.storage.minio.errors.total")
                            .tag("operation", op)
                            .description("Total MinIO storage operation errors")
                            .register(registry)
            );
            counter.increment();
        });
    }

    private double countTasksByStatus(StorageCleanupStatus status) {
        try {
            return taskRepository.countByStatus(status);
        } catch (RuntimeException ex) {
            log.debug("Failed to read task count gauge for status={}: {}", status, ex.getMessage());
            return 0d;
        }
    }

    private double oldestPendingTaskAgeSeconds() {
        try {
            Instant oldest = taskRepository.findOldestCreatedAtByStatus(StorageCleanupStatus.PENDING).orElse(null);
            return oldest == null ? 0d : Math.max(0d, Duration.between(oldest, Instant.now()).toSeconds());
        } catch (RuntimeException ex) {
            log.debug("Failed to read oldest PENDING task age gauge: {}", ex.getMessage());
            return 0d;
        }
    }

    private double countPendingDeletionAttachments() {
        try {
            return attachmentRepository.countPendingDeletion();
        } catch (RuntimeException ex) {
            log.debug("Failed to read PENDING_DELETION count gauge: {}", ex.getMessage());
            return 0d;
        }
    }

    private double oldestPendingDeletionAgeSeconds() {
        try {
            Instant oldest = attachmentRepository.findOldestPendingDeletionCreatedAt().orElse(null);
            return oldest == null ? 0d : Math.max(0d, Duration.between(oldest, Instant.now()).toSeconds());
        } catch (RuntimeException ex) {
            log.debug("Failed to read oldest PENDING_DELETION age gauge: {}", ex.getMessage());
            return 0d;
        }
    }

    private void safely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            log.debug("Ignoring storage metric recording failure: {}", ex.getMessage());
        }
    }
}
