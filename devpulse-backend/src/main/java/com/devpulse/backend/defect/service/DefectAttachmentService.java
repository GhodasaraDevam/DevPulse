package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.dto.DefectAttachmentPageResponse;
import com.devpulse.backend.defect.dto.DefectAttachmentResponse;
import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectActivityType;
import com.devpulse.backend.defect.entity.DefectAttachment;
import com.devpulse.backend.defect.entity.EvidenceCategory;
import com.devpulse.backend.defect.repository.DefectAttachmentRepository;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.issue.attachment.dto.AttachmentDownload;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentOwnershipException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.AttachmentValidationService;
import com.devpulse.backend.issue.attachment.service.AttachmentValidationService.ValidatedAttachment;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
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
 * Coordinates defect evidence uploads, downloads, soft-deletes, and storage compensation.
 * Reuses {@link AttachmentValidationService}, {@link AttachmentStorageService}, and
 * {@code storage_cleanup_tasks}. All object storage network I/O stays outside DB transactions.
 */
@Service
public class DefectAttachmentService {

    private static final Logger log = LoggerFactory.getLogger(DefectAttachmentService.class);
    private static final int MAX_PAGE_SIZE = 100;

    private final DefectAttachmentRepository attachmentRepository;
    private final DefectRepository defectRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final AttachmentValidationService validationService;
    private final AttachmentStorageService storageService;
    private final StorageCleanupTaskRepository storageCleanupTaskRepository;
    private final DefectActivityService activityService;
    private final OutboxEventService outboxEventService;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate requiresNewTransactionTemplate;

    public DefectAttachmentService(
            DefectAttachmentRepository attachmentRepository,
            DefectRepository defectRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService,
            AttachmentValidationService validationService,
            AttachmentStorageService storageService,
            StorageCleanupTaskRepository storageCleanupTaskRepository,
            DefectActivityService activityService,
            OutboxEventService outboxEventService,
            PlatformTransactionManager transactionManager
    ) {
        this.attachmentRepository = attachmentRepository;
        this.defectRepository = defectRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.validationService = validationService;
        this.storageService = storageService;
        this.storageCleanupTaskRepository = storageCleanupTaskRepository;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTransactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public DefectAttachmentResponse uploadAttachment(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            EvidenceCategory evidenceCategory,
            MultipartFile file
    ) {
        WorkspaceMember membership = authorizationService.requireQaRole(
                workspaceId, actorUserId,
                QaRole.QA, QaRole.QA_LEAD, QaRole.DEVELOPER, QaRole.PROJECT_MANAGER
        );
        Defect initialCheck = verifyAndGetDefect(workspaceId, projectId, defectId);
        if (initialCheck.isArchived()) {
            throw new DefectConflictException("Cannot upload evidence to an archived defect");
        }

        EvidenceCategory category = evidenceCategory != null ? evidenceCategory : EvidenceCategory.REPRO_EVIDENCE;

        // Validate, stage, and upload to object storage STRICTLY outside any DB transaction.
        try (ValidatedAttachment validated = validationService.validateAndStage(file)) {
            String storageKey = "defects/" + defectId + "/" + UUID.randomUUID();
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
                    Defect defect = verifyAndGetDefect(workspaceId, projectId, defectId);
                    if (defect.isArchived()) {
                        throw new DefectConflictException("Cannot upload evidence to an archived defect");
                    }
                    DefectAttachment attachment = new DefectAttachment(
                            defect,
                            membership.getUser(),
                            membership.getUser().getFullName(),
                            validated.getOriginalFilename(),
                            storageKey,
                            validated.getContentType(),
                            validated.getFileSize(),
                            validated.getChecksumSha256(),
                            category
                    );
                    DefectAttachment saved = attachmentRepository.saveAndFlush(attachment);

                    String actorRole = authorizationService.effectiveQaRole(membership);
                    activityService.recordActivity(
                            defect, membership.getUser(), actorRole, DefectActivityType.ATTACHMENT_ADDED,
                            "attachments", null,
                            Map.of(
                                    "attachmentId", saved.getId().toString(),
                                    "filename", saved.getOriginalFilename(),
                                    "evidenceCategory", saved.getEvidenceCategory().name()
                            ),
                            null, "uploaded evidence " + saved.getOriginalFilename(), Map.of()
                    );

                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("attachmentId", saved.getId().toString());
                    payload.put("defectId", defect.getId().toString());
                    payload.put("projectId", projectId.toString());
                    payload.put("workspaceId", workspaceId.toString());
                    payload.put("evidenceCategory", saved.getEvidenceCategory().name());
                    payload.put("uploadedByUserId", actorUserId.toString());
                    outboxEventService.recordEvent(
                            DomainEventTypes.AGGREGATE_DEFECT_ATTACHMENT,
                            saved.getId(),
                            DomainEventTypes.DEFECT_ATTACHMENT_ADDED,
                            payload
                    );

                    return toResponse(saved);
                });
            } catch (RuntimeException dbFailure) {
                compensateFailedUpload(workspaceId, projectId, storageKey);
                throw dbFailure;
            }
        }
    }

    @Transactional(readOnly = true)
    public DefectAttachmentPageResponse listAttachments(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            EvidenceCategory evidenceCategory,
            int page,
            int size
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetDefect(workspaceId, projectId, defectId);

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        Page<DefectAttachment> attPage = evidenceCategory != null
                ? attachmentRepository.findByDefectIdAndStatusAndEvidenceCategory(
                        defectId, AttachmentStatus.ACTIVE, evidenceCategory, pageable)
                : attachmentRepository.findByDefectIdAndStatus(defectId, AttachmentStatus.ACTIVE, pageable);

        List<DefectAttachmentResponse> content = attPage.getContent().stream().map(this::toResponse).toList();
        return new DefectAttachmentPageResponse(
                content, attPage.getNumber(), attPage.getSize(), attPage.getTotalElements(),
                attPage.getTotalPages(), attPage.isFirst(), attPage.isLast()
        );
    }

    public AttachmentDownload downloadAttachment(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID attachmentId,
            UUID actorUserId
    ) {
        DefectAttachment attachment = loadActiveAttachmentReadOnly(workspaceId, projectId, defectId, attachmentId, actorUserId);
        InputStream stream = storageService.download(attachment.getStorageKey());
        return new AttachmentDownload(
                attachment.getOriginalFilename(),
                attachment.getContentType(),
                attachment.getFileSize(),
                stream
        );
    }

    @Transactional
    public void deleteAttachment(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID attachmentId,
            UUID actorUserId
    ) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, actorUserId);
        Defect defect = verifyAndGetDefect(workspaceId, projectId, defectId);
        if (defect.isArchived()) {
            throw new DefectConflictException("Cannot delete evidence from an archived defect");
        }

        DefectAttachment attachment = attachmentRepository
                .findByIdAndDefectIdAndStatus(attachmentId, defectId, AttachmentStatus.ACTIVE)
                .orElseThrow(() -> new DefectAttachmentNotFoundException("Attachment not found"));

        boolean isUploader = attachment.getUploadedBy() != null && actorUserId.equals(attachment.getUploadedBy().getId());
        if (!isUploader && !authorizationService.isQaAdmin(membership)) {
            throw new AttachmentOwnershipException("Only the uploader or workspace ADMIN can delete this evidence");
        }

        attachment.setStatus(AttachmentStatus.PENDING_DELETION);
        attachment.setDeletedAt(Instant.now());
        attachment.setDeletedBy(membership.getUser());
        attachmentRepository.saveAndFlush(attachment);

        storageCleanupTaskRepository.insertIgnoreConflict(
                workspaceId, projectId, attachment.getStorageKey(), Instant.now()
        );

        String actorRole = authorizationService.effectiveQaRole(membership);
        activityService.recordActivity(
                defect, membership.getUser(), actorRole, DefectActivityType.ATTACHMENT_DELETED,
                "attachments",
                Map.of("attachmentId", attachmentId.toString(), "filename", attachment.getOriginalFilename()),
                null, null, "deleted evidence " + attachment.getOriginalFilename(), Map.of()
        );

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("attachmentId", attachmentId.toString());
        payload.put("defectId", defectId.toString());
        payload.put("projectId", projectId.toString());
        payload.put("workspaceId", workspaceId.toString());
        payload.put("deletedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_DEFECT_ATTACHMENT,
                attachmentId,
                DomainEventTypes.DEFECT_ATTACHMENT_DELETED,
                payload
        );
    }

    private void compensateFailedUpload(UUID workspaceId, UUID projectId, String storageKey) {
        try {
            storageService.delete(storageKey);
        } catch (RuntimeException deleteEx) {
            log.warn("Compensating storage delete failed for key={}; enqueuing cleanup task: {}",
                    storageKey, deleteEx.getMessage());
            try {
                requiresNewTransactionTemplate.executeWithoutResult(status ->
                        storageCleanupTaskRepository.insertIgnoreConflict(
                                workspaceId, projectId, storageKey, Instant.now()
                        )
                );
            } catch (RuntimeException enqueueEx) {
                log.error("Failed to enqueue cleanup task after failed upload compensation for key={}", storageKey, enqueueEx);
            }
        }
    }

    @Transactional(readOnly = true)
    protected DefectAttachment loadActiveAttachmentReadOnly(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID attachmentId,
            UUID actorUserId
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetDefect(workspaceId, projectId, defectId);
        return attachmentRepository
                .findByIdAndDefectIdAndStatus(attachmentId, defectId, AttachmentStatus.ACTIVE)
                .orElseThrow(() -> new DefectAttachmentNotFoundException("Attachment not found"));
    }

    private Defect verifyAndGetDefect(UUID workspaceId, UUID projectId, UUID defectId) {
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        return defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));
    }

    private DefectAttachmentResponse toResponse(DefectAttachment a) {
        return new DefectAttachmentResponse(
                a.getId(),
                a.getDefect().getId(),
                a.getUploadedBy() != null ? a.getUploadedBy().getId() : null,
                a.getUploadedByNameSnapshot(),
                a.getOriginalFilename(),
                a.getContentType(),
                a.getFileSize(),
                a.getChecksumSha256(),
                a.getEvidenceCategory(),
                a.getCreatedAt()
        );
    }
}
