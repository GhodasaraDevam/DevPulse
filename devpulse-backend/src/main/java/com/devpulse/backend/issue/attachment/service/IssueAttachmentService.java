package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.auth.dto.UserSummaryResponse;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.attachment.dto.AttachmentDownload;
import com.devpulse.backend.issue.attachment.dto.IssueAttachmentPageResponse;
import com.devpulse.backend.issue.attachment.dto.IssueAttachmentResponse;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentValidationService.ValidatedAttachment;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Coordinates authorized issue attachment uploads, listings, downloads, deletions,
 * storage/database compensation, and synchronous issue activity recording.
 */
@Service
public class IssueAttachmentService {

    private static final Logger log = LoggerFactory.getLogger(IssueAttachmentService.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final IssueAttachmentRepository attachmentRepository;
    private final IssueRepository issueRepository;
    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final AttachmentValidationService validationService;
    private final AttachmentStorageService storageService;
    private final IssueActivityService activityService;
    private final OutboxEventService outboxEventService;
    private final StorageCleanupTaskRepository storageCleanupTaskRepository;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate requiresNewTransactionTemplate;

    public IssueAttachmentService(
            IssueAttachmentRepository attachmentRepository,
            IssueRepository issueRepository,
            ProjectRepository projectRepository,
            UserRepository userRepository,
            WorkspaceAuthorizationService authorizationService,
            AttachmentValidationService validationService,
            AttachmentStorageService storageService,
            IssueActivityService activityService,
            OutboxEventService outboxEventService,
            StorageCleanupTaskRepository storageCleanupTaskRepository,
            PlatformTransactionManager transactionManager
    ) {
        this.attachmentRepository = attachmentRepository;
        this.issueRepository = issueRepository;
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
        this.authorizationService = authorizationService;
        this.validationService = validationService;
        this.storageService = storageService;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
        this.storageCleanupTaskRepository = storageCleanupTaskRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public IssueAttachmentResponse uploadAttachment(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID actorUserId,
            MultipartFile file
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetIssue(workspaceId, projectId, issueId);

        try (ValidatedAttachment validated = validationService.validateAndStage(file)) {
            String storageKey = generateStorageKey(issueId);

            try (InputStream contentStream = validated.openStream()) {
                storageService.store(
                        storageKey,
                        contentStream,
                        validated.getFileSize(),
                        validated.getContentType()
                );
            } catch (IOException ex) {
                throw new AttachmentStorageException("Failed to read staged attachment for upload", ex);
            }

            try {
                return transactionTemplate.execute(status -> {
                    // Serialize attachment metadata persistence with issue/project/workspace deletions on the project row.
                    projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
                            .orElseThrow(() -> new ProjectNotFoundException("Project not found"));
                    Issue managedIssue = issueRepository.findByIdAndProjectId(issueId, projectId)
                            .orElseThrow(() -> new IssueNotFoundException("Issue not found"));
                    User uploader = userRepository.getReferenceById(actorUserId);

                    IssueAttachment attachment = new IssueAttachment(
                            managedIssue,
                            uploader,
                            validated.getOriginalFilename(),
                            storageKey,
                            validated.getContentType(),
                            validated.getFileSize(),
                            validated.getChecksumSha256()
                    );
                    IssueAttachment saved = attachmentRepository.saveAndFlush(attachment);

                    activityService.recordActivity(
                            managedIssue,
                            uploader,
                            IssueActivityType.ATTACHMENT_ADDED,
                            "uploaded attachment " + saved.getOriginalFilename(),
                            Map.of(
                                    "attachmentId", saved.getId().toString(),
                                    "originalFilename", saved.getOriginalFilename(),
                                    "contentType", saved.getContentType(),
                                    "fileSize", saved.getFileSize()
                            )
                    );

                    Map<String, Object> eventPayload = new LinkedHashMap<>();
                    eventPayload.put("attachmentId", saved.getId().toString());
                    eventPayload.put("issueId", managedIssue.getId().toString());
                    eventPayload.put("projectId", projectId.toString());
                    eventPayload.put("workspaceId", workspaceId.toString());
                    eventPayload.put("originalFilename", saved.getOriginalFilename());
                    eventPayload.put("contentType", saved.getContentType());
                    eventPayload.put("fileSize", saved.getFileSize());
                    eventPayload.put("checksumSha256", saved.getChecksumSha256());
                    eventPayload.put("uploadedByUserId", actorUserId.toString());
                    outboxEventService.recordEvent(
                            DomainEventTypes.AGGREGATE_ISSUE_ATTACHMENT,
                            saved.getId(),
                            DomainEventTypes.ISSUE_ATTACHMENT_ADDED,
                            eventPayload
                    );

                    return toResponse(saved, uploader);
                });
            } catch (RuntimeException ex) {
                compensateFailedMetadataPersistence(workspaceId, projectId, issueId, storageKey);
                throw ex;
            }
        }
    }

    @Transactional(readOnly = true)
    public IssueAttachmentPageResponse listAttachments(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID actorUserId,
            int page,
            int size
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetIssue(workspaceId, projectId, issueId);

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(
                safePage,
                safeSize,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );

        Page<IssueAttachment> attachmentPage = attachmentRepository.findByIssueIdAndStatus(
                issueId,
                AttachmentStatus.ACTIVE,
                pageable
        );
        List<IssueAttachmentResponse> content = attachmentPage.getContent().stream()
                .map(attachment -> toResponse(attachment, attachment.getUploadedBy()))
                .toList();

        return new IssueAttachmentPageResponse(
                content,
                attachmentPage.getNumber(),
                attachmentPage.getSize(),
                attachmentPage.getTotalElements(),
                attachmentPage.getTotalPages(),
                attachmentPage.isFirst(),
                attachmentPage.isLast()
        );
    }

    @Transactional(readOnly = true)
    public AttachmentDownload downloadAttachment(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID attachmentId,
            UUID actorUserId
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetIssue(workspaceId, projectId, issueId);

        IssueAttachment attachment = attachmentRepository.findByIdAndIssueIdAndStatus(
                        attachmentId,
                        issueId,
                        AttachmentStatus.ACTIVE
                )
                .orElseThrow(() -> new IssueAttachmentNotFoundException("Attachment not found"));

        InputStream content = storageService.download(attachment.getStorageKey());
        return new AttachmentDownload(
                attachment.getOriginalFilename(),
                attachment.getContentType(),
                attachment.getFileSize(),
                content
        );
    }

    /**
     * Deletes an attachment owned by the authenticated uploader using a two-phase recoverable state:
     * <ol>
     *   <li>Tx 1: Verify ownership and mark the attachment {@code PENDING_DELETION} (hiding it from list/download).</li>
     *   <li>Storage: Delete the object from MinIO. On failure, revert status to {@code ACTIVE} so metadata is preserved.</li>
     *   <li>Tx 2: Record {@code ATTACHMENT_DELETED} activity and delete the metadata row.</li>
     * </ol>
     * If Tx 2 fails after MinIO deletion succeeded, the row remains {@code PENDING_DELETION} (never {@code ACTIVE})
     * so it cannot be served as a valid file and can be finalized by reconciliation.
     */
    public void deleteAttachment(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID attachmentId,
            UUID actorUserId
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);

        String storageKey = transactionTemplate.execute(status -> {
            verifyAndGetIssue(workspaceId, projectId, issueId);
            IssueAttachment attachment = attachmentRepository.findByIdAndIssueIdAndStatus(
                            attachmentId,
                            issueId,
                            AttachmentStatus.ACTIVE
                    )
                    .orElseThrow(() -> new IssueAttachmentNotFoundException("Attachment not found"));

            if (!attachment.getUploadedBy().getId().equals(actorUserId)) {
                throw new AttachmentOwnershipException("Only the original uploader can delete this attachment");
            }

            attachment.setStatus(AttachmentStatus.PENDING_DELETION);
            attachmentRepository.saveAndFlush(attachment);
            return attachment.getStorageKey();
        });

        try {
            storageService.delete(storageKey);
        } catch (RuntimeException storageEx) {
            revertPendingDeletion(attachmentId, storageKey);
            throw storageEx;
        }

        try {
            transactionTemplate.executeWithoutResult(status -> {
                IssueAttachment pending = attachmentRepository.findById(attachmentId).orElse(null);
                if (pending == null) {
                    return;
                }
                activityService.recordActivity(
                        pending.getIssue(),
                        pending.getUploadedBy(),
                        IssueActivityType.ATTACHMENT_DELETED,
                        "deleted attachment " + pending.getOriginalFilename(),
                        Map.of(
                                "attachmentId", pending.getId().toString(),
                                "originalFilename", pending.getOriginalFilename(),
                                "contentType", pending.getContentType(),
                                "fileSize", pending.getFileSize()
                        )
                );

                Map<String, Object> eventPayload = new LinkedHashMap<>();
                eventPayload.put("attachmentId", pending.getId().toString());
                eventPayload.put("issueId", issueId.toString());
                eventPayload.put("projectId", projectId.toString());
                eventPayload.put("workspaceId", workspaceId.toString());
                eventPayload.put("originalFilename", pending.getOriginalFilename());
                eventPayload.put("contentType", pending.getContentType());
                eventPayload.put("fileSize", pending.getFileSize());
                eventPayload.put("deletedByUserId", actorUserId.toString());
                outboxEventService.recordEvent(
                        DomainEventTypes.AGGREGATE_ISSUE_ATTACHMENT,
                        pending.getId(),
                        DomainEventTypes.ISSUE_ATTACHMENT_DELETED,
                        eventPayload
                );

                attachmentRepository.delete(pending);
                attachmentRepository.flush();
            });
        } catch (RuntimeException dbEx) {
            log.error(
                    "PENDING_DELETION_FINALIZE_FAILED: MinIO object '{}' was deleted, but finalizing metadata row '{}' failed. Row remains PENDING_DELETION for reconciliation.",
                    storageKey,
                    attachmentId,
                    dbEx
            );
            throw dbEx;
        }
    }

    private void revertPendingDeletion(UUID attachmentId, String storageKey) {
        try {
            transactionTemplate.executeWithoutResult(status ->
                    attachmentRepository.findById(attachmentId).ifPresent(attachment -> {
                        if (attachment.getStatus() == AttachmentStatus.PENDING_DELETION) {
                            attachment.setStatus(AttachmentStatus.ACTIVE);
                            attachmentRepository.saveAndFlush(attachment);
                        }
                    })
            );
        } catch (RuntimeException revertEx) {
            log.error(
                    "Failed to revert PENDING_DELETION for attachment '{}' (storageKey='{}') after MinIO delete failure",
                    attachmentId,
                    storageKey,
                    revertEx
            );
        }
    }

    private void compensateFailedMetadataPersistence(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            String storageKey
    ) {
        try {
            storageService.delete(storageKey);
        } catch (RuntimeException cleanupEx) {
            log.warn(
                    "Synchronous upload compensation failed for storageKey='{}' (workspaceId='{}', projectId='{}', issueId='{}'); scheduling durable cleanup task",
                    storageKey,
                    workspaceId,
                    projectId,
                    issueId,
                    cleanupEx
            );
            try {
                requiresNewTransactionTemplate.executeWithoutResult(status ->
                        storageCleanupTaskRepository.insertIgnoreConflict(
                                workspaceId,
                                projectId,
                                storageKey,
                                Instant.now()
                        )
                );
            } catch (RuntimeException fallbackEx) {
                log.error(
                        "ORPHANED_OBJECT: Failed both synchronous MinIO compensation and durable cleanup-task fallback for storageKey='{}' (workspaceId='{}', projectId='{}', issueId='{}')",
                        storageKey,
                        workspaceId,
                        projectId,
                        issueId,
                        fallbackEx
                );
            }
        }
    }

    private String generateStorageKey(UUID issueId) {
        return "issues/" + issueId + "/" + UUID.randomUUID();
    }

    private Issue verifyAndGetIssue(UUID workspaceId, UUID projectId, UUID issueId) {
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        return issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));
    }

    private IssueAttachmentResponse toResponse(IssueAttachment attachment, User uploader) {
        UserSummaryResponse uploaderSummary = new UserSummaryResponse(
                uploader.getId(),
                uploader.getFullName(),
                uploader.getEmail()
        );
        return new IssueAttachmentResponse(
                attachment.getId(),
                attachment.getIssue().getId(),
                attachment.getOriginalFilename(),
                attachment.getContentType(),
                attachment.getFileSize(),
                attachment.getChecksumSha256(),
                uploaderSummary,
                attachment.getCreatedAt()
        );
    }
}
