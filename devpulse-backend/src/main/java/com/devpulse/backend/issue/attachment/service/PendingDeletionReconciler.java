package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.attachment.config.StorageCleanupProperties;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.entity.Project;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled reconciler for stuck {@link AttachmentStatus#PENDING_DELETION} attachment records.
 * Checks object existence in MinIO outside DB locks, then atomically finalizes metadata deletion
 * (and queues a durable {@code StorageCleanupTask} if the MinIO object still exists).
 */
@Component
public class PendingDeletionReconciler {

    private static final Logger log = LoggerFactory.getLogger(PendingDeletionReconciler.class);

    private final IssueAttachmentRepository attachmentRepository;
    private final StorageCleanupTaskRepository storageCleanupTaskRepository;
    private final AttachmentStorageService storageService;
    private final IssueActivityService activityService;
    private final OutboxEventService outboxEventService;
    private final StorageCleanupProperties properties;
    private final TransactionTemplate transactionTemplate;
    private volatile boolean shuttingDown = false;

    public PendingDeletionReconciler(
            IssueAttachmentRepository attachmentRepository,
            StorageCleanupTaskRepository storageCleanupTaskRepository,
            AttachmentStorageService storageService,
            IssueActivityService activityService,
            OutboxEventService outboxEventService,
            StorageCleanupProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.attachmentRepository = attachmentRepository;
        this.storageCleanupTaskRepository = storageCleanupTaskRepository;
        this.storageService = storageService;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @PreDestroy
    void onShutdown() {
        this.shuttingDown = true;
    }

    @Scheduled(fixedDelayString = "${app.storage.cleanup.reconciliation-interval-ms:60000}")
    public void scheduledReconcile() {
        if (!properties.isReconciliationEnabled() || shuttingDown) {
            return;
        }
        reconcilePendingDeletions();
    }

    public int reconcilePendingDeletions() {
        if (shuttingDown) {
            return 0;
        }
        Instant cutoff = Instant.now().minusSeconds(properties.getPendingDeletionGraceSeconds());
        List<UUID> candidateIds = attachmentRepository.findStuckPendingDeletionIds(
                cutoff,
                properties.getReconciliationBatchSize()
        );
        if (candidateIds == null || candidateIds.isEmpty()) {
            return 0;
        }

        int reconciled = 0;
        for (UUID attachmentId : candidateIds) {
            if (shuttingDown) {
                break;
            }
            if (reconcileSingle(attachmentId)) {
                reconciled++;
            }
        }
        return reconciled;
    }

    public boolean reconcileSingle(UUID attachmentId) {
        String storageKey = transactionTemplate.execute(status -> {
            IssueAttachment attachment = attachmentRepository.findById(attachmentId).orElse(null);
            if (attachment == null || attachment.getStatus() != AttachmentStatus.PENDING_DELETION) {
                return null;
            }
            return attachment.getStorageKey();
        });
        if (storageKey == null) {
            return false;
        }

        boolean objectExists;
        try {
            objectExists = storageService.exists(storageKey);
        } catch (RuntimeException storageEx) {
            log.warn(
                    "Skipping PENDING_DELETION reconciliation for attachmentId={} storageKey='{}': storage unreachable",
                    attachmentId,
                    storageKey,
                    storageEx
            );
            return false;
        }

        Boolean finalized = transactionTemplate.execute(status -> {
            IssueAttachment current = attachmentRepository.findByIdForUpdate(attachmentId).orElse(null);
            if (current == null || current.getStatus() != AttachmentStatus.PENDING_DELETION) {
                return false;
            }

            Issue issue = current.getIssue();
            Project project = issue.getProject();
            UUID projectId = project.getId();
            UUID workspaceId = project.getWorkspace().getId();

            if (objectExists) {
                storageCleanupTaskRepository.insertIgnoreConflict(
                        workspaceId,
                        projectId,
                        current.getStorageKey(),
                        Instant.now()
                );
            }

            activityService.recordActivity(
                    issue,
                    current.getUploadedBy(),
                    IssueActivityType.ATTACHMENT_DELETED,
                    "deleted attachment " + current.getOriginalFilename(),
                    Map.of(
                            "attachmentId", current.getId().toString(),
                            "originalFilename", current.getOriginalFilename(),
                            "contentType", current.getContentType(),
                            "fileSize", current.getFileSize()
                    )
            );

            Map<String, Object> eventPayload = new LinkedHashMap<>();
            eventPayload.put("attachmentId", current.getId().toString());
            eventPayload.put("issueId", issue.getId().toString());
            eventPayload.put("projectId", projectId.toString());
            eventPayload.put("workspaceId", workspaceId.toString());
            eventPayload.put("originalFilename", current.getOriginalFilename());
            eventPayload.put("contentType", current.getContentType());
            eventPayload.put("fileSize", current.getFileSize());
            eventPayload.put("deletedByUserId", current.getUploadedBy().getId().toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_ISSUE_ATTACHMENT,
                    current.getId(),
                    DomainEventTypes.ISSUE_ATTACHMENT_DELETED,
                    eventPayload
            );

            attachmentRepository.delete(current);
            attachmentRepository.flush();
            return true;
        });

        if (Boolean.TRUE.equals(finalized)) {
            log.info(
                    "Reconciled stuck PENDING_DELETION attachmentId={} storageKey='{}' objectExists={}",
                    attachmentId,
                    storageKey,
                    objectExists
            );
            return true;
        }
        return false;
    }
}
