package com.devpulse.backend.issue.comment.service;

import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.comment.dto.CreateIssueCommentRequest;
import com.devpulse.backend.issue.comment.dto.IssueCommentPageResponse;
import com.devpulse.backend.issue.comment.dto.IssueCommentResponse;
import com.devpulse.backend.issue.comment.dto.UpdateIssueCommentRequest;
import com.devpulse.backend.issue.comment.entity.IssueComment;
import com.devpulse.backend.issue.comment.repository.IssueCommentRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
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
 * Service implementing author-scoped issue comments and synchronous activity recording.
 */
@Service
public class IssueCommentService {

    private static final int MAX_PAGE_SIZE = 100;

    private final IssueCommentRepository commentRepository;
    private final IssueRepository issueRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final IssueActivityService activityService;
    private final OutboxEventService outboxEventService;

    public IssueCommentService(
            IssueCommentRepository commentRepository,
            IssueRepository issueRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService,
            IssueActivityService activityService,
            OutboxEventService outboxEventService
    ) {
        this.commentRepository = commentRepository;
        this.issueRepository = issueRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
    }

    @Transactional
    public IssueCommentResponse createComment(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID authorUserId,
            CreateIssueCommentRequest request
    ) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, authorUserId);
        Issue issue = verifyAndGetIssue(workspaceId, projectId, issueId);

        IssueComment comment = new IssueComment(issue, membership.getUser(), request.content().trim());
        IssueComment saved = commentRepository.saveAndFlush(comment);

        activityService.recordActivity(
                issue,
                membership.getUser(),
                IssueActivityType.COMMENT_ADDED,
                "added a comment",
                Map.of("commentId", saved.getId().toString())
        );

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("commentId", saved.getId().toString());
        eventPayload.put("issueId", issue.getId().toString());
        eventPayload.put("projectId", projectId.toString());
        eventPayload.put("workspaceId", workspaceId.toString());
        eventPayload.put("authorId", authorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE_COMMENT,
                saved.getId(),
                DomainEventTypes.ISSUE_COMMENT_CREATED,
                eventPayload
        );

        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public IssueCommentPageResponse listComments(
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
                Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"))
        );

        Page<IssueComment> commentPage = commentRepository.findByIssueId(issueId, pageable);
        List<IssueCommentResponse> content = commentPage.getContent().stream()
                .map(this::toResponse)
                .toList();

        return new IssueCommentPageResponse(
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
    public IssueCommentResponse updateComment(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID commentId,
            UUID actorUserId,
            UpdateIssueCommentRequest request
    ) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, actorUserId);
        Issue issue = verifyAndGetIssue(workspaceId, projectId, issueId);

        IssueComment comment = commentRepository.findByIdAndIssueId(commentId, issueId)
                .orElseThrow(() -> new IssueCommentNotFoundException("Comment not found"));

        if (!comment.getAuthor().getId().equals(actorUserId)) {
            throw new CommentOwnershipException("Only the comment author can edit this comment");
        }

        String trimmedContent = request.content().trim();
        if (!comment.getContent().equals(trimmedContent)) {
            comment.setContent(trimmedContent);
            comment = commentRepository.saveAndFlush(comment);

            activityService.recordActivity(
                    issue,
                    membership.getUser(),
                    IssueActivityType.COMMENT_UPDATED,
                    "updated a comment",
                    Map.of("commentId", comment.getId().toString())
            );

            Map<String, Object> eventPayload = new LinkedHashMap<>();
            eventPayload.put("commentId", comment.getId().toString());
            eventPayload.put("issueId", issue.getId().toString());
            eventPayload.put("projectId", projectId.toString());
            eventPayload.put("workspaceId", workspaceId.toString());
            eventPayload.put("authorId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_ISSUE_COMMENT,
                    comment.getId(),
                    DomainEventTypes.ISSUE_COMMENT_UPDATED,
                    eventPayload
            );
        }

        return toResponse(comment);
    }

    @Transactional
    public void deleteComment(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID commentId,
            UUID actorUserId
    ) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, actorUserId);
        Issue issue = verifyAndGetIssue(workspaceId, projectId, issueId);

        IssueComment comment = commentRepository.findByIdAndIssueId(commentId, issueId)
                .orElseThrow(() -> new IssueCommentNotFoundException("Comment not found"));

        if (!comment.getAuthor().getId().equals(actorUserId)) {
            throw new CommentOwnershipException("Only the comment author can delete this comment");
        }

        activityService.recordActivity(
                issue,
                membership.getUser(),
                IssueActivityType.COMMENT_DELETED,
                "deleted a comment",
                Map.of("commentId", comment.getId().toString())
        );

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("commentId", comment.getId().toString());
        eventPayload.put("issueId", issue.getId().toString());
        eventPayload.put("projectId", projectId.toString());
        eventPayload.put("workspaceId", workspaceId.toString());
        eventPayload.put("deletedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE_COMMENT,
                comment.getId(),
                DomainEventTypes.ISSUE_COMMENT_DELETED,
                eventPayload
        );

        commentRepository.delete(comment);
    }

    private Issue verifyAndGetIssue(UUID workspaceId, UUID projectId, UUID issueId) {
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        return issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));
    }

    private IssueCommentResponse toResponse(IssueComment comment) {
        User author = comment.getAuthor();
        return new IssueCommentResponse(
                comment.getId(),
                comment.getIssue().getId(),
                author.getId(),
                author.getFullName(),
                author.getEmail(),
                comment.getContent(),
                comment.getCreatedAt(),
                comment.getUpdatedAt()
        );
    }
}
