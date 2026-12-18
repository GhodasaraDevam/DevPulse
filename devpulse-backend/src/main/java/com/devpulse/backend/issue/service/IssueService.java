package com.devpulse.backend.issue.service;

import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.dto.CreateIssueRequest;
import com.devpulse.backend.issue.dto.IssueLabelResponse;
import com.devpulse.backend.issue.dto.IssuePageResponse;
import com.devpulse.backend.issue.dto.IssueResponse;
import com.devpulse.backend.issue.dto.UpdateIssueRequest;
import com.devpulse.backend.issue.dto.UpdateIssueStatusRequest;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssueLabel;
import com.devpulse.backend.issue.entity.IssueLabelAssignment;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueLabelAssignmentRepository;
import com.devpulse.backend.issue.repository.IssueLabelRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueKeyGeneratorService.GeneratedIssueKey;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.sprint.entity.SprintIssue;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service implementing workspace/project-scoped issue lifecycle, filtering, status transitions, and RBAC.
 */
@Service
public class IssueService {

    private static final int MAX_PAGE_SIZE = 100;

    private static final Map<IssueStatus, Set<IssueStatus>> ALLOWED_TRANSITIONS = buildAllowedTransitions();

    private final IssueRepository issueRepository;
    private final IssueLabelRepository issueLabelRepository;
    private final IssueLabelAssignmentRepository assignmentRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceMemberRepository workspaceMemberRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final IssueKeyGeneratorService keyGeneratorService;
    private final IssueActivityService activityService;
    private final OutboxEventService outboxEventService;
    private final IssueAttachmentRepository issueAttachmentRepository;
    private final StorageCleanupTaskRepository storageCleanupTaskRepository;

    public IssueService(
            IssueRepository issueRepository,
            IssueLabelRepository issueLabelRepository,
            IssueLabelAssignmentRepository assignmentRepository,
            ProjectRepository projectRepository,
            WorkspaceMemberRepository workspaceMemberRepository,
            WorkspaceAuthorizationService authorizationService,
            IssueKeyGeneratorService keyGeneratorService,
            IssueActivityService activityService,
            OutboxEventService outboxEventService,
            IssueAttachmentRepository issueAttachmentRepository,
            StorageCleanupTaskRepository storageCleanupTaskRepository
    ) {
        this.issueRepository = issueRepository;
        this.issueLabelRepository = issueLabelRepository;
        this.assignmentRepository = assignmentRepository;
        this.projectRepository = projectRepository;
        this.workspaceMemberRepository = workspaceMemberRepository;
        this.authorizationService = authorizationService;
        this.keyGeneratorService = keyGeneratorService;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
        this.issueAttachmentRepository = issueAttachmentRepository;
        this.storageCleanupTaskRepository = storageCleanupTaskRepository;
    }

    @Transactional
    public IssueResponse createIssue(
            UUID workspaceId,
            UUID projectId,
            UUID reporterUserId,
            CreateIssueRequest request
    ) {
        WorkspaceMember reporterMembership = authorizationService.requireMembership(workspaceId, reporterUserId);
        GeneratedIssueKey generated = keyGeneratorService.generateNextIssueKey(workspaceId, projectId);

        User assignee = resolveActiveWorkspaceAssignee(workspaceId, request.assigneeId());
        List<IssueLabel> validatedLabels = resolveWorkspaceLabels(workspaceId, request.labelIds());

        Issue issue = new Issue(
                generated.project(),
                generated.issueKey(),
                request.title().trim(),
                normalizeDescription(request.description()),
                request.issueType(),
                IssueStatus.BACKLOG,
                request.priority(),
                reporterMembership.getUser(),
                assignee,
                request.dueDate()
        );

        Issue savedIssue = issueRepository.saveAndFlush(issue);
        List<IssueLabelResponse> labelResponses = replaceLabelAssignments(savedIssue, workspaceId, validatedLabels);

        activityService.recordActivity(
                savedIssue,
                reporterMembership.getUser(),
                IssueActivityType.ISSUE_CREATED,
                "created this issue",
                Map.of(
                        "issueKey", savedIssue.getIssueKey(),
                        "issueType", savedIssue.getIssueType().name(),
                        "priority", savedIssue.getPriority().name(),
                        "status", savedIssue.getStatus().name()
                )
        );

        Map<String, Object> createdPayload = new LinkedHashMap<>();
        createdPayload.put("issueId", savedIssue.getId().toString());
        createdPayload.put("workspaceId", workspaceId.toString());
        createdPayload.put("projectId", projectId.toString());
        createdPayload.put("issueKey", savedIssue.getIssueKey());
        createdPayload.put("title", savedIssue.getTitle());
        createdPayload.put("issueType", savedIssue.getIssueType().name());
        createdPayload.put("status", savedIssue.getStatus().name());
        createdPayload.put("priority", savedIssue.getPriority().name());
        createdPayload.put("reporterId", reporterUserId.toString());
        createdPayload.put("assigneeId", assignee != null ? assignee.getId().toString() : null);
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE,
                savedIssue.getId(),
                DomainEventTypes.ISSUE_CREATED,
                createdPayload
        );

        return toResponse(savedIssue, workspaceId, labelResponses);
    }

    @Transactional(readOnly = true)
    public IssuePageResponse listIssues(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            IssueStatus status,
            IssuePriority priority,
            IssueType issueType,
            UUID assigneeId,
            UUID reporterId,
            UUID labelId,
            String search,
            Pageable pageable
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);

        Pageable boundedPageable = enforceMaxPageSize(pageable);
        Specification<Issue> spec = buildFilterSpec(
                projectId, status, priority, issueType, assigneeId, reporterId, labelId, null, search
        );

        Page<Issue> page = issueRepository.findAll(spec, boundedPageable);
        List<UUID> issueIds = page.getContent().stream().map(Issue::getId).toList();

        Map<UUID, List<IssueLabelResponse>> labelsByIssueId = issueIds.isEmpty()
                ? Map.of()
                : assignmentRepository.findByIdIssueIdIn(issueIds).stream()
                        .collect(Collectors.groupingBy(
                                a -> a.getId().getIssueId(),
                                Collectors.mapping(
                                        a -> IssueLabelService.toResponse(a.getLabel(), workspaceId),
                                        Collectors.toList()
                                )
                        ));

        List<IssueResponse> content = page.getContent().stream()
                .map(issue -> toResponse(issue, workspaceId, labelsByIssueId.getOrDefault(issue.getId(), List.of())))
                .toList();

        return new IssuePageResponse(
                content,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    @Transactional(readOnly = true)
    public IssueResponse getIssue(UUID workspaceId, UUID projectId, UUID issueId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);

        Issue issue = issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));

        List<IssueLabelResponse> labels = loadIssueLabels(issueId, workspaceId);
        return toResponse(issue, workspaceId, labels);
    }

    @Transactional
    public IssueResponse updateIssue(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID actorUserId,
            UpdateIssueRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);

        Issue issue = issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));

        User actor = actorMembership.getUser();
        Map<String, Object> generalChanges = new LinkedHashMap<>();

        if (request.title() != null) {
            String trimmedTitle = request.title().trim();
            if (trimmedTitle.length() < 2) {
                throw new IllegalArgumentException("Issue title must be between 2 and 200 characters");
            }
            if (!Objects.equals(issue.getTitle(), trimmedTitle)) {
                generalChanges.put("title", Map.of("from", issue.getTitle(), "to", trimmedTitle));
                issue.setTitle(trimmedTitle);
            }
        }

        if (request.description() != null) {
            String newDesc = normalizeDescription(request.description());
            if (!Objects.equals(issue.getDescription(), newDesc)) {
                generalChanges.put("descriptionUpdated", true);
                issue.setDescription(newDesc);
            }
        }

        if (request.issueType() != null && issue.getIssueType() != request.issueType()) {
            generalChanges.put("issueType", Map.of("from", issue.getIssueType().name(), "to", request.issueType().name()));
            issue.setIssueType(request.issueType());
        }

        IssuePriority oldPriority = issue.getPriority();
        boolean priorityChanged = request.priority() != null && oldPriority != request.priority();
        if (priorityChanged) {
            issue.setPriority(request.priority());
        }

        User oldAssignee = issue.getAssignee();
        UUID oldAssigneeId = oldAssignee != null ? oldAssignee.getId() : null;
        User newAssignee = oldAssignee;
        boolean assigneeChanged = false;
        if (request.assigneeId() != null && !Objects.equals(oldAssigneeId, request.assigneeId())) {
            newAssignee = resolveActiveWorkspaceAssignee(workspaceId, request.assigneeId());
            issue.setAssignee(newAssignee);
            assigneeChanged = true;
        }

        LocalDate oldDueDate = issue.getDueDate();
        boolean dueDateChanged = request.dueDate() != null && !Objects.equals(oldDueDate, request.dueDate());
        if (dueDateChanged) {
            issue.setDueDate(request.dueDate());
        }

        Issue saved = issueRepository.saveAndFlush(issue);

        if (!generalChanges.isEmpty()) {
            activityService.recordActivity(
                    saved,
                    actor,
                    IssueActivityType.ISSUE_UPDATED,
                    "updated issue details",
                    generalChanges
            );
        }

        if (priorityChanged) {
            activityService.recordActivity(
                    saved,
                    actor,
                    IssueActivityType.PRIORITY_CHANGED,
                    "changed priority from " + oldPriority + " to " + request.priority(),
                    Map.of("from", oldPriority.name(), "to", request.priority().name())
            );

            Map<String, Object> priorityPayload = new LinkedHashMap<>();
            priorityPayload.put("issueId", saved.getId().toString());
            priorityPayload.put("workspaceId", workspaceId.toString());
            priorityPayload.put("projectId", projectId.toString());
            priorityPayload.put("issueKey", saved.getIssueKey());
            priorityPayload.put("fromPriority", oldPriority.name());
            priorityPayload.put("toPriority", request.priority().name());
            priorityPayload.put("changedByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_ISSUE,
                    saved.getId(),
                    DomainEventTypes.ISSUE_PRIORITY_CHANGED,
                    priorityPayload
            );
        }

        if (assigneeChanged) {
            Map<String, Object> assigneeMeta = new LinkedHashMap<>();
            assigneeMeta.put("fromAssigneeId", oldAssigneeId != null ? oldAssigneeId.toString() : null);
            assigneeMeta.put("toAssigneeId", newAssignee.getId().toString());
            assigneeMeta.put("toAssigneeName", newAssignee.getFullName());
            activityService.recordActivity(
                    saved,
                    actor,
                    IssueActivityType.ASSIGNEE_CHANGED,
                    "assigned the issue to " + newAssignee.getFullName(),
                    assigneeMeta
            );

            Map<String, Object> assigneePayload = new LinkedHashMap<>();
            assigneePayload.put("issueId", saved.getId().toString());
            assigneePayload.put("workspaceId", workspaceId.toString());
            assigneePayload.put("projectId", projectId.toString());
            assigneePayload.put("issueKey", saved.getIssueKey());
            assigneePayload.put("fromAssigneeId", oldAssigneeId != null ? oldAssigneeId.toString() : null);
            assigneePayload.put("toAssigneeId", newAssignee.getId().toString());
            assigneePayload.put("changedByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_ISSUE,
                    saved.getId(),
                    DomainEventTypes.ISSUE_ASSIGNEE_CHANGED,
                    assigneePayload
            );
        }

        if (dueDateChanged) {
            Map<String, Object> dueDateMeta = new LinkedHashMap<>();
            dueDateMeta.put("from", oldDueDate != null ? oldDueDate.toString() : null);
            dueDateMeta.put("to", request.dueDate().toString());
            activityService.recordActivity(
                    saved,
                    actor,
                    IssueActivityType.DUE_DATE_CHANGED,
                    "changed due date to " + request.dueDate(),
                    dueDateMeta
            );
        }

        List<IssueLabelResponse> labels;
        boolean labelsChanged = false;
        if (request.labelIds() != null) {
            List<IssueLabelResponse> existingLabels = loadIssueLabels(issueId, workspaceId);
            List<IssueLabel> validatedLabels = resolveWorkspaceLabels(workspaceId, request.labelIds());
            labels = replaceLabelAssignments(saved, workspaceId, validatedLabels);
            recordLabelChanges(saved, actor, existingLabels, labels);
            Set<UUID> beforeIds = existingLabels.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());
            Set<UUID> afterIds = labels.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());
            labelsChanged = !beforeIds.equals(afterIds);
        } else {
            labels = loadIssueLabels(issueId, workspaceId);
        }

        if (!generalChanges.isEmpty() || dueDateChanged || labelsChanged) {
            Map<String, Object> updatedPayload = new LinkedHashMap<>();
            updatedPayload.put("issueId", saved.getId().toString());
            updatedPayload.put("workspaceId", workspaceId.toString());
            updatedPayload.put("projectId", projectId.toString());
            updatedPayload.put("issueKey", saved.getIssueKey());
            updatedPayload.put("title", saved.getTitle());
            updatedPayload.put("dueDateUpdated", dueDateChanged);
            updatedPayload.put("labelsUpdated", labelsChanged);
            updatedPayload.put("updatedByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_ISSUE,
                    saved.getId(),
                    DomainEventTypes.ISSUE_UPDATED,
                    updatedPayload
            );
        }

        return toResponse(saved, workspaceId, labels);
    }

    @Transactional
    public IssueResponse updateIssueStatus(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID actorUserId,
            UpdateIssueStatusRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);

        Issue issue = issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));

        IssueStatus currentStatus = issue.getStatus();
        IssueStatus targetStatus = request.status();
        Set<IssueStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(currentStatus, Set.of());
        if (!allowed.contains(targetStatus)) {
            throw new InvalidIssueTransitionException(
                    "Transition from " + currentStatus + " to " + targetStatus + " is not allowed"
            );
        }

        issue.setStatus(targetStatus);
        Issue saved = issueRepository.saveAndFlush(issue);

        activityService.recordActivity(
                saved,
                actorMembership.getUser(),
                IssueActivityType.STATUS_CHANGED,
                "changed status from " + currentStatus + " to " + targetStatus,
                Map.of("from", currentStatus.name(), "to", targetStatus.name())
        );

        Map<String, Object> statusPayload = new LinkedHashMap<>();
        statusPayload.put("issueId", saved.getId().toString());
        statusPayload.put("workspaceId", workspaceId.toString());
        statusPayload.put("projectId", projectId.toString());
        statusPayload.put("issueKey", saved.getIssueKey());
        statusPayload.put("fromStatus", currentStatus.name());
        statusPayload.put("toStatus", targetStatus.name());
        statusPayload.put("changedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE,
                saved.getId(),
                DomainEventTypes.ISSUE_STATUS_CHANGED,
                statusPayload
        );

        List<IssueLabelResponse> labels = loadIssueLabels(issueId, workspaceId);
        return toResponse(saved, workspaceId, labels);
    }

    @Transactional
    public void deleteIssue(UUID workspaceId, UUID projectId, UUID issueId, UUID actorUserId) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));

        Issue issue = issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));

        List<String> attachmentStorageKeys = issueAttachmentRepository.findStorageKeysByIssueId(issue.getId());
        if (!attachmentStorageKeys.isEmpty()) {
            Set<String> uniqueStorageKeys = attachmentStorageKeys.stream()
                    .filter(key -> key != null && !key.isBlank())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            Instant now = Instant.now();
            for (String storageKey : uniqueStorageKeys) {
                storageCleanupTaskRepository.insertIgnoreConflict(workspaceId, projectId, storageKey, now);
            }
        }

        Map<String, Object> deletedPayload = new LinkedHashMap<>();
        deletedPayload.put("issueId", issue.getId().toString());
        deletedPayload.put("workspaceId", workspaceId.toString());
        deletedPayload.put("projectId", projectId.toString());
        deletedPayload.put("issueKey", issue.getIssueKey());
        deletedPayload.put("title", issue.getTitle());
        deletedPayload.put("deletedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE,
                issue.getId(),
                DomainEventTypes.ISSUE_DELETED,
                deletedPayload
        );

        issueRepository.delete(issue);
    }

    private void verifyProjectInWorkspace(UUID workspaceId, UUID projectId) {
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
    }

    private User resolveActiveWorkspaceAssignee(UUID workspaceId, UUID assigneeId) {
        if (assigneeId == null) {
            return null;
        }
        WorkspaceMember membership = workspaceMemberRepository
                .findByIdWorkspaceIdAndIdUserId(workspaceId, assigneeId)
                .orElseThrow(() -> new InvalidIssueReferenceException("Assignee must be an active member of this workspace"));
        User user = membership.getUser();
        if (!user.isActive()) {
            throw new InvalidIssueReferenceException("Assignee must be an active member of this workspace");
        }
        return user;
    }

    private List<IssueLabel> resolveWorkspaceLabels(UUID workspaceId, List<UUID> labelIds) {
        if (labelIds == null || labelIds.isEmpty()) {
            return List.of();
        }
        Set<UUID> uniqueIds = new LinkedHashSet<>(labelIds);
        List<IssueLabel> labels = issueLabelRepository.findByWorkspaceIdAndIdIn(workspaceId, uniqueIds);
        if (labels.size() != uniqueIds.size()) {
            throw new InvalidIssueReferenceException("One or more labels do not belong to this workspace");
        }
        return labels;
    }

    private List<IssueLabelResponse> replaceLabelAssignments(
            Issue issue,
            UUID workspaceId,
            List<IssueLabel> labels
    ) {
        assignmentRepository.deleteByIdIssueId(issue.getId());
        assignmentRepository.flush();
        if (labels.isEmpty()) {
            return List.of();
        }
        List<IssueLabelAssignment> assignments = labels.stream()
                .map(label -> new IssueLabelAssignment(issue, label))
                .toList();
        assignmentRepository.saveAll(assignments);
        assignmentRepository.flush();
        return labels.stream()
                .map(label -> IssueLabelService.toResponse(label, workspaceId))
                .toList();
    }

    private List<IssueLabelResponse> loadIssueLabels(UUID issueId, UUID workspaceId) {
        return assignmentRepository.findByIdIssueId(issueId).stream()
                .map(a -> IssueLabelService.toResponse(a.getLabel(), workspaceId))
                .toList();
    }

    private void recordLabelChanges(
            Issue issue,
            User actor,
            List<IssueLabelResponse> before,
            List<IssueLabelResponse> after
    ) {
        Set<UUID> beforeIds = before.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());
        Set<UUID> afterIds = after.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());

        for (IssueLabelResponse label : after) {
            if (!beforeIds.contains(label.id())) {
                activityService.recordActivity(
                        issue,
                        actor,
                        IssueActivityType.LABEL_ADDED,
                        "added label " + label.name(),
                        Map.of("labelId", label.id().toString(), "labelName", label.name())
                );
            }
        }
        for (IssueLabelResponse label : before) {
            if (!afterIds.contains(label.id())) {
                activityService.recordActivity(
                        issue,
                        actor,
                        IssueActivityType.LABEL_REMOVED,
                        "removed label " + label.name(),
                        Map.of("labelId", label.id().toString(), "labelName", label.name())
                );
            }
        }
    }

    private Pageable enforceMaxPageSize(Pageable pageable) {
        if (pageable.getPageSize() <= MAX_PAGE_SIZE) {
            return pageable;
        }
        return PageRequest.of(pageable.getPageNumber(), MAX_PAGE_SIZE, pageable.getSort());
    }

    public static Specification<Issue> buildFilterSpec(
            UUID projectId,
            IssueStatus status,
            IssuePriority priority,
            IssueType issueType,
            UUID assigneeId,
            UUID reporterId,
            UUID labelId,
            UUID sprintId,
            String search
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("project").get("id"), projectId));

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (priority != null) {
                predicates.add(cb.equal(root.get("priority"), priority));
            }
            if (issueType != null) {
                predicates.add(cb.equal(root.get("issueType"), issueType));
            }
            if (assigneeId != null) {
                predicates.add(cb.equal(root.get("assignee").get("id"), assigneeId));
            }
            if (reporterId != null) {
                predicates.add(cb.equal(root.get("reporter").get("id"), reporterId));
            }
            if (labelId != null && query != null) {
                Subquery<UUID> subquery = query.subquery(UUID.class);
                Root<IssueLabelAssignment> assignmentRoot = subquery.from(IssueLabelAssignment.class);
                subquery.select(assignmentRoot.get("id").get("issueId"))
                        .where(
                                cb.equal(assignmentRoot.get("id").get("issueId"), root.get("id")),
                                cb.equal(assignmentRoot.get("id").get("labelId"), labelId)
                        );
                predicates.add(cb.exists(subquery));
            }
            if (sprintId != null && query != null) {
                Subquery<UUID> sprintSubquery = query.subquery(UUID.class);
                Root<SprintIssue> sprintIssueRoot = sprintSubquery.from(SprintIssue.class);
                sprintSubquery.select(sprintIssueRoot.get("id").get("issueId"))
                        .where(
                                cb.equal(sprintIssueRoot.get("id").get("issueId"), root.get("id")),
                                cb.equal(sprintIssueRoot.get("id").get("sprintId"), sprintId)
                        );
                predicates.add(cb.exists(sprintSubquery));
            }
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("title")), pattern),
                        cb.like(cb.lower(root.get("issueKey")), pattern)
                ));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private String normalizeDescription(String description) {
        if (description == null) {
            return null;
        }
        String trimmed = description.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private IssueResponse toResponse(Issue issue, UUID workspaceId, List<IssueLabelResponse> labels) {
        return new IssueResponse(
                issue.getId(),
                workspaceId,
                issue.getProject().getId(),
                issue.getIssueKey(),
                issue.getTitle(),
                issue.getDescription(),
                issue.getIssueType(),
                issue.getStatus(),
                issue.getPriority(),
                issue.getReporter().getId(),
                issue.getAssignee() != null ? issue.getAssignee().getId() : null,
                issue.getDueDate(),
                labels,
                issue.getCreatedAt(),
                issue.getUpdatedAt()
        );
    }

    private static Map<IssueStatus, Set<IssueStatus>> buildAllowedTransitions() {
        Map<IssueStatus, Set<IssueStatus>> map = new EnumMap<>(IssueStatus.class);
        map.put(IssueStatus.BACKLOG, Set.of(IssueStatus.TODO, IssueStatus.CANCELLED));
        map.put(IssueStatus.TODO, Set.of(IssueStatus.IN_PROGRESS, IssueStatus.BACKLOG, IssueStatus.CANCELLED));
        map.put(IssueStatus.IN_PROGRESS, Set.of(IssueStatus.IN_REVIEW, IssueStatus.TODO, IssueStatus.CANCELLED));
        map.put(IssueStatus.IN_REVIEW, Set.of(IssueStatus.IN_PROGRESS, IssueStatus.DONE, IssueStatus.CANCELLED));
        map.put(IssueStatus.DONE, Set.of(IssueStatus.TODO));
        map.put(IssueStatus.CANCELLED, Set.of(IssueStatus.TODO));
        return map;
    }
}
