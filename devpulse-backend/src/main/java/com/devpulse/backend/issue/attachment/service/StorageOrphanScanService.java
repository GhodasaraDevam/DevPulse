package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.attachment.dto.StorageOrphanCandidateResponse;
import com.devpulse.backend.issue.attachment.dto.StorageOrphanScanResponse;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService.StoredObjectPage;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService.StoredObjectSummary;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Strictly read-only orphan-object scanner comparing a bounded page of MinIO objects
 * against attachment metadata and cleanup tasks.
 *
 * <p>Because DevPulse attachment keys ({@code issues/{issueId}/{uuid}}) are not workspace-prefixed,
 * this global bucket scan is restricted to workspace ADMINs and never mutates or deletes objects.
 */
@Service
public class StorageOrphanScanService {

    private static final int DEFAULT_MAX_KEYS = 50;
    private static final int MAX_KEYS_CAP = 200;

    private final AttachmentStorageService storageService;
    private final IssueAttachmentRepository attachmentRepository;
    private final StorageCleanupTaskRepository taskRepository;
    private final WorkspaceAuthorizationService authorizationService;

    public StorageOrphanScanService(
            AttachmentStorageService storageService,
            IssueAttachmentRepository attachmentRepository,
            StorageCleanupTaskRepository taskRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.storageService = storageService;
        this.attachmentRepository = attachmentRepository;
        this.taskRepository = taskRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public StorageOrphanScanResponse scanOrphans(
            UUID workspaceId,
            UUID actorUserId,
            String continuationToken,
            Integer maxKeys
    ) {
        authorizationService.requireAdmin(workspaceId, actorUserId);

        int boundedMaxKeys = maxKeys == null
                ? DEFAULT_MAX_KEYS
                : Math.min(Math.max(maxKeys, 1), MAX_KEYS_CAP);

        StoredObjectPage page = storageService.listObjects(continuationToken, boundedMaxKeys);
        List<StoredObjectSummary> objects = page.objects();
        if (objects.isEmpty()) {
            boolean complete = !page.truncated();
            return new StorageOrphanScanResponse(
                    List.of(),
                    0,
                    page.truncated(),
                    page.nextContinuationToken(),
                    complete,
                    complete ? "COMPLETED" : "INCOMPLETE_TRUNCATED"
            );
        }

        List<String> keys = objects.stream().map(StoredObjectSummary::key).toList();
        Set<String> knownAttachmentKeys = new HashSet<>(attachmentRepository.findExistingStorageKeys(keys));
        Set<String> knownCleanupKeys = new HashSet<>(taskRepository.findExistingStorageKeys(keys));

        List<StorageOrphanCandidateResponse> orphans = objects.stream()
                .filter(obj -> !knownAttachmentKeys.contains(obj.key()))
                .map(obj -> new StorageOrphanCandidateResponse(
                        obj.key(),
                        obj.sizeBytes(),
                        obj.lastModified(),
                        knownCleanupKeys.contains(obj.key())
                ))
                .toList();

        boolean complete = !page.truncated();
        return new StorageOrphanScanResponse(
                orphans,
                objects.size(),
                page.truncated(),
                page.nextContinuationToken(),
                complete,
                complete ? "COMPLETED" : "INCOMPLETE_TRUNCATED"
        );
    }
}
