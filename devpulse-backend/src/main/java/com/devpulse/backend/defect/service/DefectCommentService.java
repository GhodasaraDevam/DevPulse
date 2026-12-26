package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.dto.CreateDefectCommentRequest;
import com.devpulse.backend.defect.dto.DefectCommentPageResponse;
import com.devpulse.backend.defect.dto.DefectCommentResponse;
import com.devpulse.backend.defect.dto.UpdateDefectCommentRequest;
import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectActivityType;
import com.devpulse.backend.defect.entity.DefectComment;
import com.devpulse.backend.defect.repository.DefectCommentRepository;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.issue.comment.service.CommentOwnershipException;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service implementing defect comments with internal QA-only visibility,
 * author-scoped edits/deletions, audit recording, and atomic outbox events.
 */
@Service
public class DefectCommentService {

    private static final int MAX_PAGE_SIZE = 100;

    private final DefectCommentRepository commentRepository;
    private final DefectRepository defectRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final DefectActivityService activityService;
    private final OutboxEventService outboxEventService;

    public DefectCommentService(
            DefectCommentRepository commentRepository,
            DefectRepository defectRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService,
            DefectActivityService activityService,
            OutboxEventService outboxEventService
    ) {
        this.commentRepository = commentRepository;
        this.defectRepository = defectRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
    }

    @Transactional
    public DefectCommentResponse createComment(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            CreateDefectCommentRequest request
    ) {
        WorkspaceMember membership = authorizationService.requireQaRole(
                workspaceId, actorUserId,
                QaRole.QA, QaRole.QA_LEAD, QaRole.DEVELOPER, QaRole.PROJECT_MANAGER
        );
        if (request.internal() && !canViewInternalComments(membership)) {
            throw new InsufficientWorkspaceRoleException(
                    "Only QA, QA_LEAD, or workspace ADMIN can post internal QA comments"
            );
        }

        Defect defect = verifyAndGetDefect(workspaceId, projectId, defectId);
        if (defect.isArchived()) {
            throw new DefectConflictException("Cannot comment on an archived defect");
        }

        DefectComment comment = new DefectComment(
                defect,
                membership.getUser(),
                membership.getUser().getFullName(),
                request.content().trim(),
                request.internal()
        );
        DefectComment saved = commentRepository.saveAndFlush(comment);

        String actorRole = authorizationService.effectiveQaRole(membership);
        activityService.recordActivity(
                defect, membership.getUser(), actorRole, DefectActivityType.COMMENT_ADDED,
                "comments", null, Map.of("commentId", saved.getId().toString(), "internal", saved.isInternal()),
                null, saved.isInternal() ? "added an internal QA comment" : "added a comment", Map.of()
        );

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("commentId", saved.getId().toString());
        payload.put("defectId", defect.getId().toString());
        payload.put("projectId", projectId.toString());
        payload.put("workspaceId", workspaceId.toString());
        payload.put("authorId", actorUserId.toString());
        payload.put("internal", saved.isInternal());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_DEFECT_COMMENT,
                saved.getId(),
                DomainEventTypes.DEFECT_COMMENT_CREATED,
                payload
        );

        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public DefectCommentPageResponse listComments(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            int page,
            int size
    ) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetDefect(workspaceId, projectId, defectId);

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")));

        boolean allowInternal = canViewInternalComments(membership);
        Page<DefectComment> commentPage = commentRepository.findByDefectId(defectId, pageable);
        List<DefectCommentResponse> content = commentPage.getContent().stream()
                .filter(c -> allowInternal || !c.isInternal())
                .map(this::toResponse)
                .toList();

        return new DefectCommentPageResponse(
                content,
                commentPage.getNumber(),
                commentPage.getSize(),
                commentPage.getTotalElements(),
                commentPage.getTotalPages(),
                commentPage.isFirst(),
                commentPage.isLast()
        );
    }

    @Transactional
    public DefectCommentResponse updateComment(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID commentId,
            UUID actorUserId,
            UpdateDefectCommentRequest request
    ) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, actorUserId);
        Defect defect = verifyAndGetDefect(workspaceId, projectId, defectId);
        if (defect.isArchived()) {
            throw new DefectConflictException("Cannot edit comments on an archived defect");
        }
        DefectComment comment = commentRepository.findByIdAndDefectId(commentId, defectId)
                .orElseThrow(() -> new DefectCommentNotFoundException("Comment not found"));

        if (comment.getAuthor() == null || !actorUserId.equals(comment.getAuthor().getId())) {
            throw new CommentOwnershipException("Only the comment author can edit this comment");
        }

        comment.setContent(request.content().trim());
        DefectComment saved = commentRepository.saveAndFlush(comment);

        activityService.recordActivity(
                defect, membership.getUser(), authorizationService.effectiveQaRole(membership),
                DefectActivityType.COMMENT_UPDATED, "comments", null,
                Map.of("commentId", saved.getId().toString()), null, "updated a comment", Map.of()
        );
        return toResponse(saved);
    }

    @Transactional
    public void deleteComment(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID commentId,
            UUID actorUserId
    ) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, actorUserId);
        Defect defect = verifyAndGetDefect(workspaceId, projectId, defectId);
        if (defect.isArchived()) {
            throw new DefectConflictException("Cannot delete comments on an archived defect");
        }
        DefectComment comment = commentRepository.findByIdAndDefectId(commentId, defectId)
                .orElseThrow(() -> new DefectCommentNotFoundException("Comment not found"));

        boolean isAuthor = comment.getAuthor() != null && actorUserId.equals(comment.getAuthor().getId());
        if (!isAuthor && !authorizationService.isQaAdmin(membership)) {
            throw new CommentOwnershipException("Only the comment author or workspace ADMIN can delete this comment");
        }

        commentRepository.delete(comment);
        activityService.recordActivity(
                defect, membership.getUser(), authorizationService.effectiveQaRole(membership),
                DefectActivityType.COMMENT_DELETED, "comments",
                Map.of("commentId", commentId.toString()), null, null, "deleted a comment", Map.of()
        );
    }

    private boolean canViewInternalComments(WorkspaceMember membership) {
        if (authorizationService.isQaAdmin(membership)) {
            return true;
        }
        QaRole qaRole = membership.getQaRole();
        return qaRole == QaRole.QA || qaRole == QaRole.QA_LEAD;
    }

    private Defect verifyAndGetDefect(UUID workspaceId, UUID projectId, UUID defectId) {
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        return defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));
    }

    private DefectCommentResponse toResponse(DefectComment c) {
        return new DefectCommentResponse(
                c.getId(),
                c.getDefect().getId(),
                c.getAuthor() != null ? c.getAuthor().getId() : null,
                c.getAuthorNameSnapshot(),
                c.getContent(),
                c.isInternal(),
                c.getCreatedAt(),
                c.getUpdatedAt()
        );
    }
}
