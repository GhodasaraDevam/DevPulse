package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.attachment.dto.StorageCleanupRetryResponse;
import com.devpulse.backend.issue.attachment.dto.StorageCleanupTaskPageResponse;
import com.devpulse.backend.issue.attachment.dto.StorageCleanupTaskSummaryResponse;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workspace ADMIN-only operational service for inspecting and requeueing FAILED storage cleanup tasks.
 */
@Service
public class StorageCleanupAdminService {

    private static final Logger log = LoggerFactory.getLogger(StorageCleanupAdminService.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final StorageCleanupTaskRepository taskRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final StorageCleanupMetrics metrics;

    public StorageCleanupAdminService(
            StorageCleanupTaskRepository taskRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this(taskRepository, authorizationService, null);
    }

    @Autowired
    public StorageCleanupAdminService(
            StorageCleanupTaskRepository taskRepository,
            WorkspaceAuthorizationService authorizationService,
            StorageCleanupMetrics metrics
    ) {
        this.taskRepository = taskRepository;
        this.authorizationService = authorizationService;
        this.metrics = metrics;
    }

    @Transactional(readOnly = true)
    public StorageCleanupTaskPageResponse listFailedTasks(
            UUID workspaceId,
            UUID actorUserId,
            int page,
            int size
    ) {
        authorizationService.requireAdmin(workspaceId, actorUserId);

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Page<StorageCleanupTask> taskPage = taskRepository.findByWorkspaceIdAndStatusOrderByCreatedAtDesc(
                workspaceId,
                StorageCleanupStatus.FAILED,
                PageRequest.of(safePage, safeSize)
        );

        List<StorageCleanupTaskSummaryResponse> items = taskPage.getContent().stream()
                .map(task -> new StorageCleanupTaskSummaryResponse(
                        task.getId(),
                        task.getWorkspaceId(),
                        task.getProjectId(),
                        task.getStorageKey(),
                        task.getStatus(),
                        task.getAttempts(),
                        task.getNextAttemptAt(),
                        task.getLastError(),
                        task.getCreatedAt(),
                        task.getCompletedAt()
                ))
                .toList();

        return new StorageCleanupTaskPageResponse(
                items,
                taskPage.getNumber(),
                taskPage.getSize(),
                taskPage.getTotalElements(),
                taskPage.getTotalPages(),
                taskPage.isFirst(),
                taskPage.isLast()
        );
    }

    @Transactional
    public StorageCleanupRetryResponse retryFailedTask(
            UUID workspaceId,
            UUID taskId,
            UUID actorUserId
    ) {
        authorizationService.requireAdmin(workspaceId, actorUserId);

        StorageCleanupTask task = taskRepository.findByIdAndWorkspaceIdForUpdate(taskId, workspaceId)
                .orElseThrow(() -> new StorageCleanupTaskNotFoundException("Storage cleanup task not found"));

        if (task.getStatus() != StorageCleanupStatus.FAILED) {
            throw new StorageCleanupTaskConflictException(
                    "Only FAILED storage cleanup tasks can be retried; current status is " + task.getStatus()
            );
        }

        Instant now = Instant.now();
        task.setStatus(StorageCleanupStatus.PENDING);
        task.setAttempts(0);
        task.setNextAttemptAt(now);
        task.setLockedAt(null);
        task.setLockedBy(null);
        task.setClaimToken(null);
        task.setLastError(null);
        task.setCompletedAt(null);

        StorageCleanupTask saved = taskRepository.saveAndFlush(task);
        if (metrics != null) {
            metrics.recordRetry("admin");
        }
        log.info(
                "AUDIT storage_cleanup_task_retried actorUserId={} workspaceId={} projectId={} taskId={} storageKey={}",
                actorUserId,
                workspaceId,
                saved.getProjectId(),
                saved.getId(),
                saved.getStorageKey()
        );

        return new StorageCleanupRetryResponse(
                saved.getId(),
                saved.getWorkspaceId(),
                saved.getProjectId(),
                saved.getStatus(),
                saved.getAttempts(),
                saved.getNextAttemptAt()
        );
    }
}
