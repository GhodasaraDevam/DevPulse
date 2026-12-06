package com.devpulse.backend.sprint.service;

import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.dto.IssueLabelResponse;
import com.devpulse.backend.issue.dto.IssuePageResponse;
import com.devpulse.backend.issue.dto.IssueResponse;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.repository.IssueLabelAssignmentRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueLabelService;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.sprint.dto.CreateSprintRequest;
import com.devpulse.backend.sprint.dto.SprintPageResponse;
import com.devpulse.backend.sprint.dto.SprintResponse;
import com.devpulse.backend.sprint.dto.UpdateSprintRequest;
import com.devpulse.backend.sprint.entity.Sprint;
import com.devpulse.backend.sprint.entity.SprintIssue;
import com.devpulse.backend.sprint.entity.SprintStatus;
import com.devpulse.backend.sprint.repository.SprintIssueRepository;
import com.devpulse.backend.sprint.repository.SprintRepository;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service implementing sprint lifecycle, issue assignment, concurrency locking, and RBAC.
 */
@Service
public class SprintService {

    private static final int MAX_PAGE_SIZE = 100;

    private final SprintRepository sprintRepository;
    private final SprintIssueRepository sprintIssueRepository;
    private final ProjectRepository projectRepository;
    private final IssueRepository issueRepository;
    private final IssueLabelAssignmentRepository labelAssignmentRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final IssueActivityService activityService;
    private final OutboxEventService outboxEventService;

    public SprintService(
            SprintRepository sprintRepository,
            SprintIssueRepository sprintIssueRepository,
            ProjectRepository projectRepository,
            IssueRepository issueRepository,
            IssueLabelAssignmentRepository labelAssignmentRepository,
            WorkspaceAuthorizationService authorizationService,
            IssueActivityService activityService,
            OutboxEventService outboxEventService
    ) {
        this.sprintRepository = sprintRepository;
        this.sprintIssueRepository = sprintIssueRepository;
        this.projectRepository = projectRepository;
        this.issueRepository = issueRepository;
        this.labelAssignmentRepository = labelAssignmentRepository;
        this.authorizationService = authorizationService;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
    }

    @Transactional
    public SprintResponse createSprint(UUID workspaceId, UUID projectId, UUID actorUserId, CreateSprintRequest request) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        Project project = verifyAndGetProject(workspaceId, projectId);
        validateDateRange(request.startDate(), request.endDate());

        Sprint sprint = new Sprint(
                project,
                request.name().trim(),
                normalizeGoal(request.goal()),
                request.startDate(),
                request.endDate()
        );
        Sprint saved = sprintRepository.saveAndFlush(sprint);
        Map<String, Object> createdPayload = new LinkedHashMap<>();
        createdPayload.put("sprintId", saved.getId().toString());
        createdPayload.put("workspaceId", workspaceId.toString());
        createdPayload.put("projectId", projectId.toString());
        createdPayload.put("name", saved.getName());
        createdPayload.put("status", saved.getStatus().name());
        createdPayload.put("startDate", saved.getStartDate().toString());
        createdPayload.put("endDate", saved.getEndDate().toString());
        createdPayload.put("createdByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_SPRINT,
                saved.getId(),
                DomainEventTypes.SPRINT_CREATED,
                createdPayload
        );
        return toResponse(saved, workspaceId, 0L);
    }

    @Transactional(readOnly = true)
    public SprintPageResponse listSprints(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            SprintStatus status,
            Pageable pageable
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetProject(workspaceId, projectId);

        Pageable boundedPageable = enforceMaxPageSize(pageable);
        Page<Sprint> page = status == null
                ? sprintRepository.findByProjectId(projectId, boundedPageable)
                : sprintRepository.findByProjectIdAndStatus(projectId, status, boundedPageable);

        List<UUID> sprintIds = page.getContent().stream().map(Sprint::getId).toList();
        Map<UUID, Long> countsBySprintId = loadIssueCounts(sprintIds);

        List<SprintResponse> content = page.getContent().stream()
                .map(sprint -> toResponse(sprint, workspaceId, countsBySprintId.getOrDefault(sprint.getId(), 0L)))
                .toList();

        return new SprintPageResponse(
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
    public SprintResponse getSprint(UUID workspaceId, UUID projectId, UUID sprintId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetProject(workspaceId, projectId);

        Sprint sprint = sprintRepository.findByIdAndProjectId(sprintId, projectId)
                .orElseThrow(() -> new SprintNotFoundException("Sprint not found"));
        long issueCount = sprintIssueRepository.countByIdSprintId(sprintId);
        return toResponse(sprint, workspaceId, issueCount);
    }

    @Transactional(readOnly = true)
    public IssuePageResponse listSprintIssues(
            UUID workspaceId,
            UUID projectId,
            UUID sprintId,
            UUID actorUserId,
            Pageable pageable
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetProject(workspaceId, projectId);
        if (sprintRepository.findByIdAndProjectId(sprintId, projectId).isEmpty()) {
            throw new SprintNotFoundException("Sprint not found");
        }

        Pageable boundedPageable = enforceMaxPageSize(pageable);
        Page<SprintIssue> page = sprintIssueRepository.findByIdSprintId(sprintId, boundedPageable);
        List<Issue> issues = page.getContent().stream().map(SprintIssue::getIssue).toList();
        List<UUID> issueIds = issues.stream().map(Issue::getId).toList();

        Map<UUID, List<IssueLabelResponse>> labelsByIssueId = issueIds.isEmpty()
                ? Map.of()
                : labelAssignmentRepository.findByIdIssueIdIn(issueIds).stream()
                        .collect(Collectors.groupingBy(
                                a -> a.getId().getIssueId(),
                                Collectors.mapping(
                                        a -> IssueLabelService.toResponse(a.getLabel(), workspaceId),
                                        Collectors.toList()
                                )
                        ));

        List<IssueResponse> content = issues.stream()
                .map(issue -> new IssueResponse(
                        issue.getId(),
                        workspaceId,
                        projectId,
                        issue.getIssueKey(),
                        issue.getTitle(),
                        issue.getDescription(),
                        issue.getIssueType(),
                        issue.getStatus(),
                        issue.getPriority(),
                        issue.getReporter().getId(),
                        issue.getAssignee() != null ? issue.getAssignee().getId() : null,
                        issue.getDueDate(),
                        labelsByIssueId.getOrDefault(issue.getId(), List.of()),
                        issue.getCreatedAt(),
                        issue.getUpdatedAt()
                ))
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

    @Transactional
    public SprintResponse updateSprint(
            UUID workspaceId,
            UUID projectId,
            UUID sprintId,
            UUID actorUserId,
            UpdateSprintRequest request
    ) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        verifyAndGetProject(workspaceId, projectId);

        Sprint sprint = sprintRepository.findByIdAndProjectIdForUpdate(sprintId, projectId)
                .orElseThrow(() -> new SprintNotFoundException("Sprint not found"));

        if (sprint.getStatus() == SprintStatus.COMPLETED
                && (request.startDate() != null || request.endDate() != null)) {
            throw new InvalidSprintTransitionException("Cannot change dates of a completed sprint");
        }

        boolean changed = false;
        if (request.name() != null) {
            String trimmedName = request.name().trim();
            if (trimmedName.length() < 2) {
                throw new InvalidSprintReferenceException("Sprint name must be between 2 and 150 characters");
            }
            if (!Objects.equals(sprint.getName(), trimmedName)) {
                sprint.setName(trimmedName);
                changed = true;
            }
        }

        if (request.goal() != null) {
            String normalizedGoal = normalizeGoal(request.goal());
            if (!Objects.equals(sprint.getGoal(), normalizedGoal)) {
                sprint.setGoal(normalizedGoal);
                changed = true;
            }
        }

        LocalDate newStart = request.startDate() != null ? request.startDate() : sprint.getStartDate();
        LocalDate newEnd = request.endDate() != null ? request.endDate() : sprint.getEndDate();
        validateDateRange(newStart, newEnd);
        if (!Objects.equals(sprint.getStartDate(), newStart) || !Objects.equals(sprint.getEndDate(), newEnd)) {
            sprint.setStartDate(newStart);
            sprint.setEndDate(newEnd);
            changed = true;
        }

        Sprint saved = sprintRepository.saveAndFlush(sprint);
        if (changed) {
            Map<String, Object> updatedPayload = new LinkedHashMap<>();
            updatedPayload.put("sprintId", saved.getId().toString());
            updatedPayload.put("workspaceId", workspaceId.toString());
            updatedPayload.put("projectId", projectId.toString());
            updatedPayload.put("name", saved.getName());
            updatedPayload.put("startDate", saved.getStartDate().toString());
            updatedPayload.put("endDate", saved.getEndDate().toString());
            updatedPayload.put("updatedByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_SPRINT,
                    saved.getId(),
                    DomainEventTypes.SPRINT_UPDATED,
                    updatedPayload
            );
        }
        long issueCount = sprintIssueRepository.countByIdSprintId(sprintId);
        return toResponse(saved, workspaceId, issueCount);
    }

    @Transactional
    public SprintResponse startSprint(UUID workspaceId, UUID projectId, UUID sprintId, UUID actorUserId) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);

        // Lock parent project row to serialize concurrent sprint starts in the same project
        projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));

        Sprint sprint = sprintRepository.findByIdAndProjectIdForUpdate(sprintId, projectId)
                .orElseThrow(() -> new SprintNotFoundException("Sprint not found"));

        if (sprint.getStatus() != SprintStatus.PLANNED) {
            throw new InvalidSprintTransitionException("Only PLANNED sprints can be started");
        }

        if (sprintRepository.existsByProjectIdAndStatus(projectId, SprintStatus.ACTIVE)) {
            throw new SprintConflictException("Another sprint is already active in this project");
        }

        sprint.setStatus(SprintStatus.ACTIVE);
        try {
            Sprint saved = sprintRepository.saveAndFlush(sprint);
            Map<String, Object> startedPayload = new LinkedHashMap<>();
            startedPayload.put("sprintId", saved.getId().toString());
            startedPayload.put("workspaceId", workspaceId.toString());
            startedPayload.put("projectId", projectId.toString());
            startedPayload.put("name", saved.getName());
            startedPayload.put("startedByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_SPRINT,
                    saved.getId(),
                    DomainEventTypes.SPRINT_STARTED,
                    startedPayload
            );
            long issueCount = sprintIssueRepository.countByIdSprintId(sprintId);
            return toResponse(saved, workspaceId, issueCount);
        } catch (DataIntegrityViolationException ex) {
            throw new SprintConflictException("Another sprint is already active in this project");
        }
    }

    @Transactional
    public SprintResponse completeSprint(UUID workspaceId, UUID projectId, UUID sprintId, UUID actorUserId) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        verifyAndGetProject(workspaceId, projectId);

        Sprint sprint = sprintRepository.findByIdAndProjectIdForUpdate(sprintId, projectId)
                .orElseThrow(() -> new SprintNotFoundException("Sprint not found"));

        if (sprint.getStatus() != SprintStatus.ACTIVE) {
            throw new InvalidSprintTransitionException("Only ACTIVE sprints can be completed");
        }

        sprint.setStatus(SprintStatus.COMPLETED);
        Sprint saved = sprintRepository.saveAndFlush(sprint);
        Map<String, Object> completedPayload = new LinkedHashMap<>();
        completedPayload.put("sprintId", saved.getId().toString());
        completedPayload.put("workspaceId", workspaceId.toString());
        completedPayload.put("projectId", projectId.toString());
        completedPayload.put("name", saved.getName());
        completedPayload.put("completedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_SPRINT,
                saved.getId(),
                DomainEventTypes.SPRINT_COMPLETED,
                completedPayload
        );
        long issueCount = sprintIssueRepository.countByIdSprintId(sprintId);
        return toResponse(saved, workspaceId, issueCount);
    }

    @Transactional
    public void deleteSprint(UUID workspaceId, UUID projectId, UUID sprintId, UUID actorUserId) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        verifyAndGetProject(workspaceId, projectId);

        Sprint sprint = sprintRepository.findByIdAndProjectIdForUpdate(sprintId, projectId)
                .orElseThrow(() -> new SprintNotFoundException("Sprint not found"));

        if (sprint.getStatus() != SprintStatus.PLANNED) {
            throw new InvalidSprintTransitionException("Only PLANNED sprints can be deleted");
        }

        Map<String, Object> deletedPayload = new LinkedHashMap<>();
        deletedPayload.put("sprintId", sprint.getId().toString());
        deletedPayload.put("workspaceId", workspaceId.toString());
        deletedPayload.put("projectId", projectId.toString());
        deletedPayload.put("name", sprint.getName());
        deletedPayload.put("deletedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_SPRINT,
                sprint.getId(),
                DomainEventTypes.SPRINT_DELETED,
                deletedPayload
        );

        sprintRepository.delete(sprint);
    }

    @Transactional
    public void addIssueToSprint(
            UUID workspaceId,
            UUID projectId,
            UUID sprintId,
            UUID issueId,
            UUID actorUserId
    ) {
        WorkspaceMember actorMembership = authorizationService.requireRole(
                workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER
        );
        verifyAndGetProject(workspaceId, projectId);

        Sprint sprint = sprintRepository.findByIdAndProjectId(sprintId, projectId)
                .orElseThrow(() -> new SprintNotFoundException("Sprint not found"));
        Issue issue = issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));

        if (sprintIssueRepository.existsByIdIssueId(issueId)) {
            throw new SprintConflictException("Issue is already assigned to a sprint");
        }

        try {
            sprintIssueRepository.saveAndFlush(new SprintIssue(sprint, issue));
        } catch (DataIntegrityViolationException ex) {
            throw new SprintConflictException("Issue is already assigned to a sprint");
        }

        activityService.recordActivity(
                issue,
                actorMembership.getUser(),
                IssueActivityType.SPRINT_ASSIGNED,
                "added this issue to sprint " + sprint.getName(),
                Map.of("sprintId", sprint.getId().toString(), "sprintName", sprint.getName())
        );

        Map<String, Object> assignedPayload = new LinkedHashMap<>();
        assignedPayload.put("sprintId", sprint.getId().toString());
        assignedPayload.put("issueId", issue.getId().toString());
        assignedPayload.put("issueKey", issue.getIssueKey());
        assignedPayload.put("projectId", projectId.toString());
        assignedPayload.put("workspaceId", workspaceId.toString());
        assignedPayload.put("assignedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_SPRINT,
                sprint.getId(),
                DomainEventTypes.SPRINT_ISSUE_ASSIGNED,
                assignedPayload
        );
    }

    @Transactional
    public void removeIssueFromSprint(
            UUID workspaceId,
            UUID projectId,
            UUID sprintId,
            UUID issueId,
            UUID actorUserId
    ) {
        WorkspaceMember actorMembership = authorizationService.requireRole(
                workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER
        );
        verifyAndGetProject(workspaceId, projectId);

        Sprint sprint = sprintRepository.findByIdAndProjectId(sprintId, projectId)
                .orElseThrow(() -> new SprintNotFoundException("Sprint not found"));
        Issue issue = issueRepository.findByIdAndProjectId(issueId, projectId)
                .orElseThrow(() -> new IssueNotFoundException("Issue not found"));

        SprintIssue assignment = sprintIssueRepository.findByIdSprintIdAndIdIssueId(sprintId, issueId)
                .orElseThrow(() -> new SprintNotFoundException("Issue is not assigned to this sprint"));
        sprintIssueRepository.delete(assignment);

        activityService.recordActivity(
                issue,
                actorMembership.getUser(),
                IssueActivityType.SPRINT_REMOVED,
                "removed this issue from sprint " + sprint.getName(),
                Map.of("sprintId", sprint.getId().toString(), "sprintName", sprint.getName())
        );

        Map<String, Object> removedPayload = new LinkedHashMap<>();
        removedPayload.put("sprintId", sprint.getId().toString());
        removedPayload.put("issueId", issue.getId().toString());
        removedPayload.put("issueKey", issue.getIssueKey());
        removedPayload.put("projectId", projectId.toString());
        removedPayload.put("workspaceId", workspaceId.toString());
        removedPayload.put("removedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_SPRINT,
                sprint.getId(),
                DomainEventTypes.SPRINT_ISSUE_REMOVED,
                removedPayload
        );
    }

    private Project verifyAndGetProject(UUID workspaceId, UUID projectId) {
        return projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));
    }

    private void validateDateRange(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null || endDate.isBefore(startDate)) {
            throw new InvalidSprintReferenceException("End date must be on or after start date");
        }
    }

    private Pageable enforceMaxPageSize(Pageable pageable) {
        if (pageable.getPageSize() <= MAX_PAGE_SIZE) {
            return pageable;
        }
        return PageRequest.of(pageable.getPageNumber(), MAX_PAGE_SIZE, pageable.getSort());
    }

    private Map<UUID, Long> loadIssueCounts(List<UUID> sprintIds) {
        if (sprintIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Long> map = new HashMap<>();
        for (Object[] row : sprintIssueRepository.countBySprintIds(sprintIds)) {
            map.put((UUID) row[0], (Long) row[1]);
        }
        return map;
    }

    private String normalizeGoal(String goal) {
        if (goal == null) {
            return null;
        }
        String trimmed = goal.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private SprintResponse toResponse(Sprint sprint, UUID workspaceId, long issueCount) {
        return new SprintResponse(
                sprint.getId(),
                workspaceId,
                sprint.getProject().getId(),
                sprint.getName(),
                sprint.getGoal(),
                sprint.getStartDate(),
                sprint.getEndDate(),
                sprint.getStatus(),
                issueCount,
                sprint.getCreatedAt(),
                sprint.getUpdatedAt()
        );
    }
}
