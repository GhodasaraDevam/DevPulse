package com.devpulse.backend.websocket.service;

import com.devpulse.backend.defect.repository.DefectAttachmentRepository;
import com.devpulse.backend.defect.repository.DefectCommentRepository;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.comment.repository.IssueCommentRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.sprint.repository.SprintRepository;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates incoming domain event envelopes and resolves the owning workspace ID from trusted
 * database relationships (or captured deletion payload context).
 */
@Service
public class WorkspaceRoutingResolver {

    private static final Set<String> SUPPORTED_EVENT_TYPES = Set.of(
            DomainEventTypes.WORKSPACE_CREATED,
            DomainEventTypes.WORKSPACE_UPDATED,
            DomainEventTypes.WORKSPACE_DELETED,
            DomainEventTypes.PROJECT_CREATED,
            DomainEventTypes.PROJECT_UPDATED,
            DomainEventTypes.PROJECT_STATUS_CHANGED,
            DomainEventTypes.PROJECT_DELETED,
            DomainEventTypes.ISSUE_CREATED,
            DomainEventTypes.ISSUE_UPDATED,
            DomainEventTypes.ISSUE_STATUS_CHANGED,
            DomainEventTypes.ISSUE_PRIORITY_CHANGED,
            DomainEventTypes.ISSUE_ASSIGNEE_CHANGED,
            DomainEventTypes.ISSUE_DELETED,
            DomainEventTypes.SPRINT_CREATED,
            DomainEventTypes.SPRINT_STARTED,
            DomainEventTypes.SPRINT_COMPLETED,
            DomainEventTypes.SPRINT_UPDATED,
            DomainEventTypes.SPRINT_DELETED,
            DomainEventTypes.SPRINT_ISSUE_ASSIGNED,
            DomainEventTypes.SPRINT_ISSUE_REMOVED,
            DomainEventTypes.ISSUE_COMMENT_CREATED,
            DomainEventTypes.ISSUE_COMMENT_UPDATED,
            DomainEventTypes.ISSUE_COMMENT_DELETED,
            DomainEventTypes.ISSUE_ATTACHMENT_ADDED,
            DomainEventTypes.ISSUE_ATTACHMENT_DELETED,
            DomainEventTypes.GITHUB_REPOSITORY_CONNECTED,
            DomainEventTypes.GITHUB_REPOSITORY_DISCONNECTED,
            DomainEventTypes.GITHUB_ISSUE_REFERENCED,
            DomainEventTypes.DEFECT_CREATED,
            DomainEventTypes.DEFECT_UPDATED,
            DomainEventTypes.DEFECT_STATUS_CHANGED,
            DomainEventTypes.DEFECT_ASSIGNEE_CHANGED,
            DomainEventTypes.DEFECT_QA_OWNER_CHANGED,
            DomainEventTypes.DEFECT_DUPLICATED,
            DomainEventTypes.DEFECT_ARCHIVED,
            DomainEventTypes.DEFECT_RESTORED,
            DomainEventTypes.DEFECT_COMMENT_CREATED,
            DomainEventTypes.DEFECT_ATTACHMENT_ADDED,
            DomainEventTypes.DEFECT_ATTACHMENT_DELETED
    );

    private final ProjectRepository projectRepository;
    private final IssueRepository issueRepository;
    private final SprintRepository sprintRepository;
    private final IssueCommentRepository commentRepository;
    private final IssueAttachmentRepository attachmentRepository;
    private final DefectRepository defectRepository;
    private final DefectCommentRepository defectCommentRepository;
    private final DefectAttachmentRepository defectAttachmentRepository;

    public WorkspaceRoutingResolver(
            ProjectRepository projectRepository,
            IssueRepository issueRepository,
            SprintRepository sprintRepository,
            IssueCommentRepository commentRepository,
            IssueAttachmentRepository attachmentRepository,
            DefectRepository defectRepository,
            DefectCommentRepository defectCommentRepository,
            DefectAttachmentRepository defectAttachmentRepository
    ) {
        this.projectRepository = projectRepository;
        this.issueRepository = issueRepository;
        this.sprintRepository = sprintRepository;
        this.commentRepository = commentRepository;
        this.attachmentRepository = attachmentRepository;
        this.defectRepository = defectRepository;
        this.defectCommentRepository = defectCommentRepository;
        this.defectAttachmentRepository = defectAttachmentRepository;
    }

    @Transactional(readOnly = true)
    public UUID resolveWorkspaceId(DomainEventEnvelope envelope) {
        if (envelope == null
                || envelope.eventId() == null
                || envelope.eventType() == null
                || envelope.aggregateType() == null
                || envelope.aggregateId() == null
                || envelope.occurredAt() == null) {
            throw new AmqpRejectAndDontRequeueException("Malformed domain event envelope");
        }

        if (!SUPPORTED_EVENT_TYPES.contains(envelope.eventType())) {
            throw new AmqpRejectAndDontRequeueException("Unsupported domain event type: " + envelope.eventType());
        }

        UUID aggregateId = envelope.aggregateId();
        Map<String, Object> payload = envelope.payload();

        return switch (envelope.aggregateType()) {
            case DomainEventTypes.AGGREGATE_WORKSPACE -> aggregateId;
            case DomainEventTypes.AGGREGATE_PROJECT -> projectRepository.findById(aggregateId)
                    .map(project -> project.getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_ISSUE -> issueRepository.findById(aggregateId)
                    .map(issue -> issue.getProject().getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_SPRINT -> sprintRepository.findById(aggregateId)
                    .map(sprint -> sprint.getProject().getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_ISSUE_COMMENT -> commentRepository.findById(aggregateId)
                    .map(comment -> comment.getIssue().getProject().getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_ISSUE_ATTACHMENT -> attachmentRepository.findById(aggregateId)
                    .map(attachment -> attachment.getIssue().getProject().getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_DEFECT -> defectRepository.findById(aggregateId)
                    .map(defect -> defect.getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_DEFECT_COMMENT -> defectCommentRepository.findById(aggregateId)
                    .map(comment -> comment.getDefect().getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_DEFECT_ATTACHMENT -> defectAttachmentRepository.findById(aggregateId)
                    .map(attachment -> attachment.getDefect().getWorkspace().getId())
                    .orElseGet(() -> extractWorkspaceIdFromPayload(payload, envelope.eventType()));
            case DomainEventTypes.AGGREGATE_GITHUB_REPOSITORY -> extractWorkspaceIdFromPayload(payload, envelope.eventType());
            default -> throw new AmqpRejectAndDontRequeueException(
                    "Unsupported aggregate type: " + envelope.aggregateType()
            );
        };
    }

    private UUID extractWorkspaceIdFromPayload(Map<String, Object> payload, String eventType) {
        if (payload == null) {
            throw new AmqpRejectAndDontRequeueException("Missing payload for event " + eventType);
        }
        Object raw = payload.get("workspaceId");
        if (raw == null) {
            throw new AmqpRejectAndDontRequeueException("Missing workspaceId in payload for event " + eventType);
        }
        try {
            return UUID.fromString(raw.toString());
        } catch (IllegalArgumentException ex) {
            throw new AmqpRejectAndDontRequeueException("Invalid workspaceId in payload for event " + eventType, ex);
        }
    }
}
