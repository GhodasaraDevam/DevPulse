package com.devpulse.backend.issue.attachment.config;

import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Actuator health contributor exposing bounded, non-sensitive operational signals for
 * storage cleanup backlog, terminal failures, and stuck PENDING_DELETION attachments.
 * Independent of livenessState so transient storage issues do not trigger app restarts.
 */
@Component("storageCleanup")
public class StorageCleanupHealthIndicator implements HealthIndicator {

    private final StorageCleanupTaskRepository taskRepository;
    private final IssueAttachmentRepository attachmentRepository;
    private final StorageCleanupProperties properties;

    public StorageCleanupHealthIndicator(
            StorageCleanupTaskRepository taskRepository,
            IssueAttachmentRepository attachmentRepository,
            StorageCleanupProperties properties
    ) {
        this.taskRepository = taskRepository;
        this.attachmentRepository = attachmentRepository;
        this.properties = properties;
    }

    @Override
    public Health health() {
        try {
            Instant now = Instant.now();
            long failedTasks = taskRepository.countByStatus(StorageCleanupStatus.FAILED);
            long pendingTasks = taskRepository.countByStatus(StorageCleanupStatus.PENDING);
            long processingTasks = taskRepository.countByStatus(StorageCleanupStatus.PROCESSING);
            Instant oldestPendingAt = taskRepository.findOldestCreatedAtByStatus(StorageCleanupStatus.PENDING)
                    .orElse(null);
            long oldestPendingAgeSeconds = oldestPendingAt == null
                    ? 0L
                    : Math.max(0L, Duration.between(oldestPendingAt, now).toSeconds());

            long pendingDeletionCount = attachmentRepository.countPendingDeletion();
            Instant oldestPendingDeletionAt = attachmentRepository.findOldestPendingDeletionCreatedAt()
                    .orElse(null);
            long oldestPendingDeletionAgeSeconds = oldestPendingDeletionAt == null
                    ? 0L
                    : Math.max(0L, Duration.between(oldestPendingDeletionAt, now).toSeconds());

            List<String> alerts = new ArrayList<>();
            if (failedTasks > 0) {
                alerts.add("FAILED_CLEANUP_TASKS_PRESENT");
            }
            if (oldestPendingAgeSeconds > properties.getHealthPendingAgeThresholdSeconds()) {
                alerts.add("PENDING_CLEANUP_AGE_EXCEEDED");
            }
            if (oldestPendingDeletionAgeSeconds > properties.getHealthPendingDeletionAgeThresholdSeconds()) {
                alerts.add("PENDING_DELETION_AGE_EXCEEDED");
            }

            boolean degraded = !alerts.isEmpty();
            Health.Builder builder = (degraded && properties.isHealthFailOnAlert())
                    ? Health.down()
                    : Health.up();

            return builder
                    .withDetail("degraded", degraded)
                    .withDetail("alerts", alerts)
                    .withDetail("pendingTasks", pendingTasks)
                    .withDetail("processingTasks", processingTasks)
                    .withDetail("failedTasks", failedTasks)
                    .withDetail("oldestPendingAgeSeconds", oldestPendingAgeSeconds)
                    .withDetail("pendingDeletionCount", pendingDeletionCount)
                    .withDetail("oldestPendingDeletionAgeSeconds", oldestPendingDeletionAgeSeconds)
                    .build();
        } catch (RuntimeException ex) {
            return Health.down()
                    .withDetail("reason", "Unable to query storage cleanup state")
                    .build();
        }
    }
}
