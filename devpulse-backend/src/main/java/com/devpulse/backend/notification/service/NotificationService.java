package com.devpulse.backend.notification.service;

import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.notification.dto.NotificationPageResponse;
import com.devpulse.backend.notification.dto.NotificationResponse;
import com.devpulse.backend.notification.dto.UnreadCountResponse;
import com.devpulse.backend.notification.entity.Notification;
import com.devpulse.backend.notification.entity.NotificationType;
import com.devpulse.backend.notification.repository.NotificationRepository;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Evaluates domain events against notification rules, persists idempotent user notifications
 * in PostgreSQL, delivers real-time STOMP notifications to {@code /user/queue/notifications},
 * and serves the authenticated user's notification REST API.
 *
 * <p>Delivery note: notifications are persisted in PostgreSQL before attempting STOMP delivery.
 * If STOMP delivery fails in the brief window after DB commit, the notification remains stored
 * and retrievable via the REST API.
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final int MAX_PAGE_SIZE = 100;
    private static final String USER_NOTIFICATIONS_DESTINATION = "/queue/notifications";

    private final NotificationRepository notificationRepository;
    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceMemberRepository workspaceMemberRepository;
    private final IssueRepository issueRepository;
    private final DefectRepository defectRepository;
    private final SimpMessagingTemplate messagingTemplate;
    private final TransactionTemplate transactionTemplate;

    @org.springframework.beans.factory.annotation.Autowired
    public NotificationService(
            NotificationRepository notificationRepository,
            WorkspaceRepository workspaceRepository,
            WorkspaceMemberRepository workspaceMemberRepository,
            IssueRepository issueRepository,
            DefectRepository defectRepository,
            SimpMessagingTemplate messagingTemplate,
            PlatformTransactionManager transactionManager
    ) {
        this.notificationRepository = notificationRepository;
        this.workspaceRepository = workspaceRepository;
        this.workspaceMemberRepository = workspaceMemberRepository;
        this.issueRepository = issueRepository;
        this.defectRepository = defectRepository;
        this.messagingTemplate = messagingTemplate;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public NotificationService(
            NotificationRepository notificationRepository,
            WorkspaceRepository workspaceRepository,
            WorkspaceMemberRepository workspaceMemberRepository,
            IssueRepository issueRepository,
            SimpMessagingTemplate messagingTemplate,
            PlatformTransactionManager transactionManager
    ) {
        this(
                notificationRepository,
                workspaceRepository,
                workspaceMemberRepository,
                issueRepository,
                null,
                messagingTemplate,
                transactionManager
        );
    }

    public void processDomainEvent(DomainEventEnvelope envelope) {
        if (envelope == null
                || envelope.eventId() == null
                || envelope.eventType() == null
                || envelope.aggregateType() == null
                || envelope.aggregateId() == null
                || envelope.occurredAt() == null) {
            throw new AmqpRejectAndDontRequeueException("Malformed domain event envelope");
        }

        List<CreatedNotification> created = transactionTemplate.execute(status -> {
            List<NotificationDraft> drafts = resolveDrafts(envelope);
            if (drafts.isEmpty()) {
                return List.of();
            }

            List<CreatedNotification> persisted = new ArrayList<>();
            for (NotificationDraft draft : drafts) {
                if (notificationRepository.existsByRecipientIdAndEventId(
                        draft.recipient().getId(), envelope.eventId())) {
                    continue;
                }

                Notification notification = new Notification(
                        draft.recipient(),
                        draft.workspace(),
                        envelope.eventId(),
                        draft.type(),
                        truncate(draft.title(), 200),
                        truncate(draft.message(), 1000),
                        draft.resourceType(),
                        draft.resourceId()
                );
                Notification saved = notificationRepository.saveAndFlush(notification);
                persisted.add(new CreatedNotification(
                        draft.recipient().getId(),
                        toResponse(saved, draft.workspace() != null ? draft.workspace().getId() : null)
                ));
            }
            return persisted;
        });

        if (created == null || created.isEmpty()) {
            return;
        }

        for (CreatedNotification item : created) {
            try {
                messagingTemplate.convertAndSendToUser(
                        item.recipientId().toString(),
                        USER_NOTIFICATIONS_DESTINATION,
                        item.response()
                );
            } catch (Exception ex) {
                log.warn("Real-time STOMP notification delivery failed for notificationId={} recipientId={}",
                        item.response().id(), item.recipientId(), ex);
            }
        }
    }

    @Transactional(readOnly = true)
    public NotificationPageResponse listNotifications(
            UUID recipientId,
            int page,
            int size,
            Boolean unreadOnly
    ) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(
                safePage,
                safeSize,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );

        Page<Notification> resultPage = Boolean.TRUE.equals(unreadOnly)
                ? notificationRepository.findByRecipientIdAndReadFalse(recipientId, pageable)
                : notificationRepository.findByRecipientId(recipientId, pageable);

        List<NotificationResponse> content = resultPage.getContent().stream()
                .map(n -> toResponse(n, n.getWorkspace() != null ? n.getWorkspace().getId() : null))
                .toList();

        return new NotificationPageResponse(
                content,
                resultPage.getNumber(),
                resultPage.getSize(),
                resultPage.getTotalElements(),
                resultPage.getTotalPages(),
                resultPage.isFirst(),
                resultPage.isLast()
        );
    }

    @Transactional(readOnly = true)
    public UnreadCountResponse getUnreadCount(UUID recipientId) {
        return new UnreadCountResponse(notificationRepository.countByRecipientIdAndReadFalse(recipientId));
    }

    @Transactional
    public NotificationResponse markAsRead(UUID notificationId, UUID recipientId) {
        notificationRepository.markAsReadIfUnread(notificationId, recipientId, Instant.now());
        Notification notification = notificationRepository.findByIdAndRecipientId(notificationId, recipientId)
                .orElseThrow(() -> new NotificationNotFoundException("Notification not found"));
        return toResponse(notification, notification.getWorkspace() != null ? notification.getWorkspace().getId() : null);
    }

    @Transactional
    public int markAllAsRead(UUID recipientId) {
        return notificationRepository.markAllAsRead(recipientId, Instant.now());
    }

    private List<NotificationDraft> resolveDrafts(DomainEventEnvelope envelope) {
        Map<String, Object> payload = envelope.payload();
        if (payload == null) {
            return List.of();
        }

        return switch (envelope.eventType()) {
            case DomainEventTypes.ISSUE_ASSIGNEE_CHANGED -> resolveIssueAssigneeChanged(envelope, payload);
            case DomainEventTypes.ISSUE_CREATED -> resolveIssueCreated(envelope, payload);
            case DomainEventTypes.ISSUE_COMMENT_CREATED -> resolveIssueCommentCreated(envelope, payload);
            case DomainEventTypes.SPRINT_STARTED -> resolveSprintEvent(envelope, payload, NotificationType.SPRINT_STARTED, true);
            case DomainEventTypes.SPRINT_COMPLETED -> resolveSprintEvent(envelope, payload, NotificationType.SPRINT_COMPLETED, false);
            case DomainEventTypes.DEFECT_ASSIGNEE_CHANGED -> resolveDefectAssigneeChanged(envelope, payload);
            case DomainEventTypes.DEFECT_QA_OWNER_CHANGED -> resolveDefectQaOwnerChanged(envelope, payload);
            case DomainEventTypes.DEFECT_STATUS_CHANGED -> resolveDefectStatusChanged(envelope, payload);
            case DomainEventTypes.DEFECT_COMMENT_CREATED -> resolveDefectCommentCreated(envelope, payload);
            default -> List.of();
        };
    }

    private List<NotificationDraft> resolveIssueAssigneeChanged(
            DomainEventEnvelope envelope,
            Map<String, Object> payload
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        UUID toAssigneeId = parseUuid(payload.get("toAssigneeId"));
        UUID changedByUserId = parseUuid(payload.get("changedByUserId"));
        if (workspaceId == null || toAssigneeId == null || toAssigneeId.equals(changedByUserId)) {
            return List.of();
        }

        WorkspaceMember member = findActiveWorkspaceMember(workspaceId, toAssigneeId);
        if (member == null) {
            return List.of();
        }

        String issueKey = stringOrDefault(payload.get("issueKey"), "an issue");
        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);
        return List.of(new NotificationDraft(
                member.getUser(),
                workspace,
                NotificationType.ISSUE_ASSIGNED,
                "Issue assigned to you",
                "You were assigned to " + issueKey,
                "ISSUE",
                envelope.aggregateId()
        ));
    }

    private List<NotificationDraft> resolveIssueCreated(
            DomainEventEnvelope envelope,
            Map<String, Object> payload
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        UUID assigneeId = parseUuid(payload.get("assigneeId"));
        if (workspaceId == null || assigneeId == null) {
            return List.of();
        }

        WorkspaceMember member = findActiveWorkspaceMember(workspaceId, assigneeId);
        if (member == null) {
            return List.of();
        }

        String issueKey = stringOrDefault(payload.get("issueKey"), "an issue");
        String title = stringOrDefault(payload.get("title"), null);
        String message = title != null
                ? "You were assigned to " + issueKey + ": " + title
                : "You were assigned to " + issueKey;

        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);
        return List.of(new NotificationDraft(
                member.getUser(),
                workspace,
                NotificationType.ISSUE_ASSIGNED,
                "New issue assigned to you",
                message,
                "ISSUE",
                envelope.aggregateId()
        ));
    }

    private List<NotificationDraft> resolveIssueCommentCreated(
            DomainEventEnvelope envelope,
            Map<String, Object> payload
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        UUID issueId = parseUuid(payload.get("issueId"));
        UUID authorId = parseUuid(payload.get("authorId"));
        if (workspaceId == null || issueId == null) {
            return List.of();
        }

        Issue issue = issueRepository.findById(issueId).orElse(null);
        if (issue == null) {
            return List.of();
        }

        Map<UUID, User> candidates = new LinkedHashMap<>();
        if (issue.getReporter() != null) {
            candidates.put(issue.getReporter().getId(), issue.getReporter());
        }
        if (issue.getAssignee() != null) {
            candidates.put(issue.getAssignee().getId(), issue.getAssignee());
        }
        if (authorId != null) {
            candidates.remove(authorId);
        }
        if (candidates.isEmpty()) {
            return List.of();
        }

        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);
        List<NotificationDraft> drafts = new ArrayList<>();
        for (UUID candidateId : candidates.keySet()) {
            WorkspaceMember member = findActiveWorkspaceMember(workspaceId, candidateId);
            if (member == null) {
                continue;
            }
            drafts.add(new NotificationDraft(
                    member.getUser(),
                    workspace,
                    NotificationType.ISSUE_COMMENTED,
                    "New comment on " + issue.getIssueKey(),
                    "A new comment was posted on " + issue.getIssueKey(),
                    "ISSUE",
                    issue.getId()
            ));
        }
        return drafts;
    }

    private List<NotificationDraft> resolveSprintEvent(
            DomainEventEnvelope envelope,
            Map<String, Object> payload,
            NotificationType notificationType,
            boolean started
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        if (workspaceId == null) {
            return List.of();
        }

        List<WorkspaceMember> privilegedMembers = workspaceMemberRepository.findByIdWorkspaceIdAndRoleIn(
                workspaceId,
                List.of(WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER)
        );
        if (privilegedMembers.isEmpty()) {
            return List.of();
        }

        String sprintName = stringOrDefault(payload.get("name"), "Sprint");
        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);

        Map<UUID, User> recipients = new LinkedHashMap<>();
        for (WorkspaceMember member : privilegedMembers) {
            User user = member.getUser();
            if (user != null && user.isActive()) {
                recipients.putIfAbsent(user.getId(), user);
            }
        }

        String verb = started ? "started" : "completed";
        List<NotificationDraft> drafts = new ArrayList<>();
        for (User recipient : recipients.values()) {
            drafts.add(new NotificationDraft(
                    recipient,
                    workspace,
                    notificationType,
                    "Sprint " + verb,
                    "Sprint '" + sprintName + "' has " + verb,
                    "SPRINT",
                    envelope.aggregateId()
            ));
        }
        return drafts;
    }

    private List<NotificationDraft> resolveDefectAssigneeChanged(
            DomainEventEnvelope envelope,
            Map<String, Object> payload
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        UUID toAssigneeId = parseUuid(payload.get("toAssigneeId"));
        UUID changedByUserId = parseUuid(payload.get("changedByUserId"));
        if (workspaceId == null || toAssigneeId == null || toAssigneeId.equals(changedByUserId)) {
            return List.of();
        }
        WorkspaceMember member = findActiveWorkspaceMember(workspaceId, toAssigneeId);
        if (member == null) {
            return List.of();
        }
        String defectKey = stringOrDefault(payload.get("defectKey"), "a defect");
        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);
        return List.of(new NotificationDraft(
                member.getUser(),
                workspace,
                NotificationType.DEFECT_ASSIGNED,
                "Defect assigned to you",
                "You were assigned to defect " + defectKey,
                "DEFECT",
                envelope.aggregateId()
        ));
    }

    private List<NotificationDraft> resolveDefectQaOwnerChanged(
            DomainEventEnvelope envelope,
            Map<String, Object> payload
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        UUID toQaOwnerId = parseUuid(payload.get("toQaOwnerId"));
        UUID changedByUserId = parseUuid(payload.get("changedByUserId"));
        if (workspaceId == null || toQaOwnerId == null || toQaOwnerId.equals(changedByUserId)) {
            return List.of();
        }
        WorkspaceMember member = findActiveWorkspaceMember(workspaceId, toQaOwnerId);
        if (member == null) {
            return List.of();
        }
        String defectKey = stringOrDefault(payload.get("defectKey"), "a defect");
        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);
        return List.of(new NotificationDraft(
                member.getUser(),
                workspace,
                NotificationType.DEFECT_QA_ASSIGNED,
                "QA ownership assigned",
                "You are now the QA owner for defect " + defectKey,
                "DEFECT",
                envelope.aggregateId()
        ));
    }

    private List<NotificationDraft> resolveDefectStatusChanged(
            DomainEventEnvelope envelope,
            Map<String, Object> payload
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        UUID defectId = parseUuid(payload.get("defectId"));
        UUID actorId = parseUuid(payload.get("changedByUserId"));
        String toStatus = stringOrDefault(payload.get("toStatus"), null);
        if (workspaceId == null || defectId == null || toStatus == null || defectRepository == null) {
            return List.of();
        }

        Defect defect = defectRepository.findByIdAndWorkspaceId(defectId, workspaceId).orElse(null);
        if (defect == null) {
            return List.of();
        }

        String defectKey = stringOrDefault(payload.get("defectKey"), defect.getDefectKey());
        Map<UUID, User> recipients = new LinkedHashMap<>();
        NotificationType type;
        String title;
        String message;

        switch (toStatus) {
            case "PENDING_QA_REVIEW" -> {
                type = NotificationType.DEFECT_REVIEW_REQUESTED;
                title = "QA review requested";
                message = "Defect " + defectKey + " is awaiting QA review";
                addQaOwnerOrLeadFallback(workspaceId, defect, actorId, recipients);
            }
            case "RESOLVED" -> {
                type = NotificationType.DEFECT_RESOLVED;
                title = "Defect ready for QA verification";
                message = "Defect " + defectKey + " was marked RESOLVED and needs independent QA verification";
                addQaOwnerOrLeadFallback(workspaceId, defect, actorId, recipients);
            }
            case "REOPENED" -> {
                type = NotificationType.DEFECT_REOPENED;
                title = "Defect reopened";
                message = "Defect " + defectKey + " was reopened by QA";
                if (defect.getAssignee() != null && !defect.getAssignee().getId().equals(actorId)) {
                    WorkspaceMember assigneeMember = findActiveWorkspaceMember(workspaceId, defect.getAssignee().getId());
                    if (assigneeMember != null) {
                        recipients.putIfAbsent(assigneeMember.getUser().getId(), assigneeMember.getUser());
                    }
                }
                if (recipients.isEmpty()) {
                    addQaOwnerOrLeadFallback(workspaceId, defect, actorId, recipients);
                }
            }
            case "VERIFIED" -> {
                type = NotificationType.DEFECT_VERIFIED;
                title = "Defect verified by QA";
                message = "Defect " + defectKey + " passed QA verification";
                addStakeholders(workspaceId, defect, actorId, false, recipients);
            }
            case "CLOSED" -> {
                type = NotificationType.DEFECT_CLOSED;
                title = "Defect closed";
                message = "Defect " + defectKey + " has been closed";
                addStakeholders(workspaceId, defect, actorId, false, recipients);
            }
            default -> {
                return List.of();
            }
        }

        if (recipients.isEmpty()) {
            return List.of();
        }
        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);
        List<NotificationDraft> drafts = new ArrayList<>();
        for (User recipient : recipients.values()) {
            drafts.add(new NotificationDraft(
                    recipient, workspace, type, title, message, "DEFECT", defectId
            ));
        }
        return drafts;
    }

    private List<NotificationDraft> resolveDefectCommentCreated(
            DomainEventEnvelope envelope,
            Map<String, Object> payload
    ) {
        UUID workspaceId = parseUuid(payload.get("workspaceId"));
        UUID defectId = parseUuid(payload.get("defectId"));
        UUID authorId = parseUuid(payload.get("authorId"));
        boolean internal = Boolean.TRUE.equals(payload.get("internal"));
        if (workspaceId == null || defectId == null || defectRepository == null) {
            return List.of();
        }

        Defect defect = defectRepository.findByIdAndWorkspaceId(defectId, workspaceId).orElse(null);
        if (defect == null) {
            return List.of();
        }

        Map<UUID, User> recipients = new LinkedHashMap<>();
        if (internal) {
            // Internal QA comments route exclusively to QA owner or active QA_LEADs.
            addQaOwnerOrLeadFallback(workspaceId, defect, authorId, recipients);
        } else {
            addStakeholders(workspaceId, defect, authorId, true, recipients);
        }
        if (recipients.isEmpty()) {
            return List.of();
        }

        Workspace workspace = workspaceRepository.findById(workspaceId).orElse(null);
        List<NotificationDraft> drafts = new ArrayList<>();
        for (User recipient : recipients.values()) {
            drafts.add(new NotificationDraft(
                    recipient,
                    workspace,
                    NotificationType.DEFECT_COMMENTED,
                    internal ? "New internal QA comment on " + defect.getDefectKey() : "New comment on " + defect.getDefectKey(),
                    "A new comment was posted on defect " + defect.getDefectKey(),
                    "DEFECT",
                    defectId
            ));
        }
        return drafts;
    }

    /**
     * Routes to the assigned active QA owner first; falls back to all active QA_LEAD members
     * in the workspace if no eligible QA owner is assigned. Deduplicates by user ID.
     */
    private void addQaOwnerOrLeadFallback(
            UUID workspaceId,
            Defect defect,
            UUID excludeUserId,
            Map<UUID, User> recipients
    ) {
        UUID qaOwnerId = defect.getQaOwner() != null ? defect.getQaOwner().getId() : null;
        if (qaOwnerId != null) {
            WorkspaceMember ownerMember = findActiveWorkspaceMember(workspaceId, qaOwnerId);
            if (ownerMember != null) {
                if (!qaOwnerId.equals(excludeUserId)) {
                    recipients.putIfAbsent(ownerMember.getUser().getId(), ownerMember.getUser());
                }
                return;
            }
        }

        List<WorkspaceMember> leads = workspaceMemberRepository.findByIdWorkspaceIdAndQaRoleIn(
                workspaceId, List.of(QaRole.QA_LEAD)
        );
        for (WorkspaceMember lead : leads) {
            User user = lead.getUser();
            if (user != null && user.isActive() && !user.getId().equals(excludeUserId)) {
                recipients.putIfAbsent(user.getId(), user);
            }
        }
    }

    private void addStakeholders(
            UUID workspaceId,
            Defect defect,
            UUID excludeUserId,
            boolean includeQaOwner,
            Map<UUID, User> recipients
    ) {
        List<UUID> candidateIds = new ArrayList<>();
        if (defect.getReporter() != null) {
            candidateIds.add(defect.getReporter().getId());
        }
        if (defect.getAssignee() != null) {
            candidateIds.add(defect.getAssignee().getId());
        }
        if (includeQaOwner && defect.getQaOwner() != null) {
            candidateIds.add(defect.getQaOwner().getId());
        }
        for (UUID candidateId : candidateIds) {
            if (candidateId == null || candidateId.equals(excludeUserId)) {
                continue;
            }
            WorkspaceMember member = findActiveWorkspaceMember(workspaceId, candidateId);
            if (member != null) {
                recipients.putIfAbsent(member.getUser().getId(), member.getUser());
            }
        }
    }

    private WorkspaceMember findActiveWorkspaceMember(UUID workspaceId, UUID userId) {
        return workspaceMemberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId)
                .filter(m -> m.getUser() != null && m.getUser().isActive())
                .orElse(null);
    }

    private UUID parseUuid(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            return UUID.fromString(raw.toString());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private String stringOrDefault(Object raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String value = raw.toString().trim();
        return value.isEmpty() ? fallback : value;
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private NotificationResponse toResponse(Notification notification, UUID workspaceId) {
        return new NotificationResponse(
                notification.getId(),
                workspaceId,
                notification.getNotificationType(),
                notification.getTitle(),
                notification.getMessage(),
                notification.getResourceType(),
                notification.getResourceId(),
                notification.isRead(),
                notification.getReadAt(),
                notification.getCreatedAt()
        );
    }

    private record NotificationDraft(
            User recipient,
            Workspace workspace,
            NotificationType type,
            String title,
            String message,
            String resourceType,
            UUID resourceId
    ) {
    }

    private record CreatedNotification(UUID recipientId, NotificationResponse response) {
    }
}
