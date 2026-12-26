package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.dto.ArchiveDefectRequest;
import com.devpulse.backend.defect.dto.AssignDefectRequest;
import com.devpulse.backend.defect.dto.CreateDefectLinkRequest;
import com.devpulse.backend.defect.dto.CreateDefectRequest;
import com.devpulse.backend.defect.dto.DefectLinkResponse;
import com.devpulse.backend.defect.dto.DefectPageResponse;
import com.devpulse.backend.defect.dto.DefectResponse;
import com.devpulse.backend.defect.dto.DefectTransitionRequest;
import com.devpulse.backend.defect.dto.UpdateDefectRequest;
import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectActivityType;
import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectLabelAssignment;
import com.devpulse.backend.defect.entity.DefectLink;
import com.devpulse.backend.defect.entity.DefectLinkType;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectResolutionType;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.defect.repository.DefectLabelAssignmentRepository;
import com.devpulse.backend.defect.repository.DefectLinkRepository;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.defect.service.DefectKeyGeneratorService.GeneratedDefectKey;
import com.devpulse.backend.issue.dto.IssueLabelResponse;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssueLabel;
import com.devpulse.backend.issue.repository.IssueLabelRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueLabelService;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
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
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core service implementing QA defect lifecycle, multi-field register filtering,
 * deadlock-safe duplicate linking, optimistic locking, archival, immutable audit logging,
 * and atomic transactional outbox event emission.
 */
@Service
public class DefectService {

    private static final int MAX_PAGE_SIZE = 100;

    private static final Map<String, String> SORT_ALLOWLIST = Map.ofEntries(
            Map.entry("createdAt", "createdAt"),
            Map.entry("updatedAt", "updatedAt"),
            Map.entry("defectKey", "defectKey"),
            Map.entry("severity", "severity"),
            Map.entry("priority", "priority"),
            Map.entry("status", "status"),
            Map.entry("dueDate", "dueDate"),
            Map.entry("reopenCount", "reopenCount"),
            Map.entry("environment", "environment"),
            Map.entry("module", "module")
    );

    private final DefectRepository defectRepository;
    private final DefectLinkRepository defectLinkRepository;
    private final DefectLabelAssignmentRepository labelAssignmentRepository;
    private final IssueLabelRepository issueLabelRepository;
    private final IssueRepository issueRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceMemberRepository workspaceMemberRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final DefectKeyGeneratorService keyGeneratorService;
    private final DefectTransitionPolicy transitionPolicy;
    private final DefectActivityService activityService;
    private final OutboxEventService outboxEventService;

    public DefectService(
            DefectRepository defectRepository,
            DefectLinkRepository defectLinkRepository,
            DefectLabelAssignmentRepository labelAssignmentRepository,
            IssueLabelRepository issueLabelRepository,
            IssueRepository issueRepository,
            ProjectRepository projectRepository,
            WorkspaceMemberRepository workspaceMemberRepository,
            WorkspaceAuthorizationService authorizationService,
            DefectKeyGeneratorService keyGeneratorService,
            DefectTransitionPolicy transitionPolicy,
            DefectActivityService activityService,
            OutboxEventService outboxEventService
    ) {
        this.defectRepository = defectRepository;
        this.defectLinkRepository = defectLinkRepository;
        this.labelAssignmentRepository = labelAssignmentRepository;
        this.issueLabelRepository = issueLabelRepository;
        this.issueRepository = issueRepository;
        this.projectRepository = projectRepository;
        this.workspaceMemberRepository = workspaceMemberRepository;
        this.authorizationService = authorizationService;
        this.keyGeneratorService = keyGeneratorService;
        this.transitionPolicy = transitionPolicy;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
    }

    @Transactional
    public DefectResponse createDefect(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            CreateDefectRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireQaRole(
                workspaceId, actorUserId,
                QaRole.QA, QaRole.QA_LEAD, QaRole.DEVELOPER, QaRole.PROJECT_MANAGER
        );
        String actorRole = authorizationService.effectiveQaRole(actorMembership);
        User actor = actorMembership.getUser();

        GeneratedDefectKey generated = keyGeneratorService.generateNextDefectKey(workspaceId, projectId);
        Issue linkedIssue = resolveWorkspaceIssue(workspaceId, request.linkedIssueId());
        List<IssueLabel> labels = resolveWorkspaceLabels(workspaceId, request.labelIds());

        Defect defect = new Defect(
                generated.project().getWorkspace(),
                generated.project(),
                generated.defectKey(),
                request.title().trim(),
                normalizeOptional(request.description()),
                normalizeOptional(request.module()),
                request.environment(),
                normalizeOptional(request.environmentDetails()),
                request.foundInBuild().trim(),
                request.stepsToReproduce().trim(),
                request.expectedResult().trim(),
                request.actualResult().trim(),
                request.severity(),
                request.priority(),
                actor,
                actor.getFullName(),
                null,
                null,
                linkedIssue,
                request.dueDate()
        );

        Defect saved = defectRepository.saveAndFlush(defect);
        List<IssueLabelResponse> labelResponses = replaceLabelAssignments(saved, workspaceId, labels);

        activityService.recordActivity(
                saved,
                actor,
                actorRole,
                DefectActivityType.DEFECT_CREATED,
                null,
                null,
                Map.of(
                        "status", saved.getStatus().name(),
                        "severity", saved.getSeverity().name(),
                        "priority", saved.getPriority().name(),
                        "foundInBuild", saved.getFoundInBuild()
                ),
                null,
                "reported defect " + saved.getDefectKey(),
                Map.of("defectKey", saved.getDefectKey())
        );

        emitDefectEvent(DomainEventTypes.DEFECT_CREATED, saved, actorUserId, actorRole, Map.of());
        return toResponse(saved, workspaceId, labelResponses);
    }

    @Transactional(readOnly = true)
    public DefectPageResponse listDefects(
            UUID workspaceId,
            UUID actorUserId,
            Set<UUID> projectIds,
            Set<DefectStatus> statuses,
            Set<DefectSeverity> severities,
            Set<DefectPriority> priorities,
            Set<DefectEnvironment> environments,
            Set<DefectResolutionType> resolutionTypes,
            Set<String> modules,
            Set<UUID> labelIds,
            UUID reporterId,
            UUID assigneeId,
            UUID qaOwnerId,
            Boolean unassigned,
            String foundInBuild,
            String fixedInBuild,
            Boolean isReopened,
            boolean includeArchived,
            Instant createdFrom,
            Instant createdTo,
            LocalDate dueBefore,
            String search,
            Pageable pageable
    ) {
        // NONE has read-only access; non-members receive 404.
        authorizationService.requireMembership(workspaceId, actorUserId);
        Pageable bounded = sanitizePageable(pageable);

        Specification<Defect> spec = buildFilterSpec(
                workspaceId, projectIds, statuses, severities, priorities, environments,
                resolutionTypes, modules, labelIds, reporterId, assigneeId, qaOwnerId,
                unassigned, foundInBuild, fixedInBuild, isReopened, includeArchived,
                createdFrom, createdTo, dueBefore, search
        );

        Page<Defect> page = defectRepository.findAll(spec, bounded);
        List<UUID> defectIds = page.getContent().stream().map(Defect::getId).toList();
        Map<UUID, List<IssueLabelResponse>> labelsByDefectId = loadLabelsBatch(defectIds, workspaceId);

        List<DefectResponse> content = page.getContent().stream()
                .map(d -> toResponse(d, workspaceId, labelsByDefectId.getOrDefault(d.getId(), List.of())))
                .toList();

        return new DefectPageResponse(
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
    public DefectResponse getDefect(UUID workspaceId, UUID projectId, UUID defectId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);
        Defect defect = defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));
        return toResponse(defect, workspaceId, loadLabels(defectId, workspaceId));
    }

    @Transactional(readOnly = true)
    public DefectResponse getDefectByWorkspace(UUID workspaceId, UUID defectId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        Defect defect = defectRepository.findByIdAndWorkspaceId(defectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));
        return toResponse(defect, workspaceId, loadLabels(defectId, workspaceId));
    }

    @Transactional
    public DefectResponse updateDefect(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            UpdateDefectRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);
        Defect defect = defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));

        ensureNotArchived(defect);
        verifyVersion(defect, request.version());

        boolean isAdmin = authorizationService.isQaAdmin(actorMembership);
        QaRole qaRole = actorMembership.getQaRole();
        String actorRole = authorizationService.effectiveQaRole(actorMembership);
        User actor = actorMembership.getUser();

        boolean isReporterOrQaOwner = (defect.getReporter() != null && actorUserId.equals(defect.getReporter().getId()))
                || (defect.getQaOwner() != null && actorUserId.equals(defect.getQaOwner().getId()));

        boolean touchesRepro = request.title() != null || request.description() != null
                || request.module() != null || request.environment() != null
                || request.environmentDetails() != null || request.foundInBuild() != null
                || request.stepsToReproduce() != null || request.expectedResult() != null
                || request.actualResult() != null;

        if (touchesRepro && !isAdmin && qaRole != QaRole.QA_LEAD && !(qaRole == QaRole.QA && isReporterOrQaOwner)) {
            throw new InsufficientWorkspaceRoleException("Insufficient QA permissions to edit defect repro details");
        }
        if (request.severity() != null && !isAdmin && qaRole != QaRole.QA_LEAD) {
            throw new InsufficientWorkspaceRoleException("Only QA_LEAD or workspace ADMIN can change defect severity");
        }
        if ((request.priority() != null || request.dueDate() != null)
                && !isAdmin && qaRole != QaRole.QA_LEAD && qaRole != QaRole.PROJECT_MANAGER) {
            throw new InsufficientWorkspaceRoleException(
                    "Only QA_LEAD, PROJECT_MANAGER, or workspace ADMIN can change priority or due date"
            );
        }
        if ((request.linkedIssueId() != null || request.clearLinkedIssue())
                && !isAdmin && qaRole != QaRole.QA_LEAD && qaRole != QaRole.PROJECT_MANAGER && qaRole != QaRole.QA) {
            throw new InsufficientWorkspaceRoleException("Insufficient QA permissions to change linked issue");
        }
        if (request.labelIds() != null && !isAdmin && qaRole == QaRole.NONE) {
            throw new InsufficientWorkspaceRoleException("Insufficient QA permissions to edit labels");
        }

        boolean changed = false;
        if (request.title() != null && !Objects.equals(defect.getTitle(), request.title().trim())) {
            String prev = defect.getTitle();
            defect.setTitle(request.title().trim());
            recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "title", prev, defect.getTitle());
            changed = true;
        }
        if (request.description() != null) {
            String val = normalizeOptional(request.description());
            if (!Objects.equals(defect.getDescription(), val)) {
                defect.setDescription(val);
                recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "description", null, Map.of("updated", true));
                changed = true;
            }
        }
        if (request.module() != null) {
            String val = normalizeOptional(request.module());
            if (!Objects.equals(defect.getModule(), val)) {
                String prev = defect.getModule();
                defect.setModule(val);
                recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "module", prev, val);
                changed = true;
            }
        }
        if (request.environment() != null && defect.getEnvironment() != request.environment()) {
            String prev = defect.getEnvironment() != null ? defect.getEnvironment().name() : null;
            defect.setEnvironment(request.environment());
            recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "environment", prev, request.environment().name());
            changed = true;
        }
        if (request.environmentDetails() != null) {
            String val = normalizeOptional(request.environmentDetails());
            if (!Objects.equals(defect.getEnvironmentDetails(), val)) {
                defect.setEnvironmentDetails(val);
                changed = true;
            }
        }
        if (request.foundInBuild() != null && !request.foundInBuild().isBlank()) {
            String val = request.foundInBuild().trim();
            if (!Objects.equals(defect.getFoundInBuild(), val)) {
                String prev = defect.getFoundInBuild();
                defect.setFoundInBuild(val);
                recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "foundInBuild", prev, val);
                changed = true;
            }
        }
        if (request.stepsToReproduce() != null && !request.stepsToReproduce().isBlank()) {
            String val = request.stepsToReproduce().trim();
            if (!Objects.equals(defect.getStepsToReproduce(), val)) {
                defect.setStepsToReproduce(val);
                recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "stepsToReproduce", null, Map.of("updated", true));
                changed = true;
            }
        }
        if (request.expectedResult() != null && !request.expectedResult().isBlank()) {
            String val = request.expectedResult().trim();
            if (!Objects.equals(defect.getExpectedResult(), val)) {
                defect.setExpectedResult(val);
                recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "expectedResult", null, Map.of("updated", true));
                changed = true;
            }
        }
        if (request.actualResult() != null && !request.actualResult().isBlank()) {
            String val = request.actualResult().trim();
            if (!Objects.equals(defect.getActualResult(), val)) {
                defect.setActualResult(val);
                recordFieldChange(defect, actor, actorRole, DefectActivityType.DEFECT_UPDATED, "actualResult", null, Map.of("updated", true));
                changed = true;
            }
        }
        if (request.severity() != null && defect.getSeverity() != request.severity()) {
            String prev = defect.getSeverity().name();
            defect.setSeverity(request.severity());
            recordFieldChange(defect, actor, actorRole, DefectActivityType.SEVERITY_CHANGED, "severity", prev, request.severity().name());
            changed = true;
        }
        if (request.priority() != null && defect.getPriority() != request.priority()) {
            String prev = defect.getPriority().name();
            defect.setPriority(request.priority());
            recordFieldChange(defect, actor, actorRole, DefectActivityType.PRIORITY_CHANGED, "priority", prev, request.priority().name());
            changed = true;
        }
        if (request.dueDate() != null && !Objects.equals(defect.getDueDate(), request.dueDate())) {
            String prev = defect.getDueDate() != null ? defect.getDueDate().toString() : null;
            defect.setDueDate(request.dueDate());
            recordFieldChange(defect, actor, actorRole, DefectActivityType.DUE_DATE_CHANGED, "dueDate", prev, request.dueDate().toString());
            changed = true;
        }
        if (request.clearLinkedIssue() && defect.getLinkedIssue() != null) {
            String prevKey = defect.getLinkedIssue().getIssueKey();
            defect.setLinkedIssue(null);
            recordFieldChange(defect, actor, actorRole, DefectActivityType.LINKED_ISSUE_CHANGED, "linkedIssue", prevKey, null);
            changed = true;
        } else if (request.linkedIssueId() != null) {
            Issue targetIssue = resolveWorkspaceIssue(workspaceId, request.linkedIssueId());
            UUID prevId = defect.getLinkedIssue() != null ? defect.getLinkedIssue().getId() : null;
            if (!Objects.equals(prevId, targetIssue.getId())) {
                String prevKey = defect.getLinkedIssue() != null ? defect.getLinkedIssue().getIssueKey() : null;
                defect.setLinkedIssue(targetIssue);
                recordFieldChange(defect, actor, actorRole, DefectActivityType.LINKED_ISSUE_CHANGED, "linkedIssue", prevKey, targetIssue.getIssueKey());
                changed = true;
            }
        }

        List<IssueLabelResponse> labels;
        if (request.labelIds() != null) {
            List<IssueLabelResponse> before = loadLabels(defectId, workspaceId);
            List<IssueLabel> validated = resolveWorkspaceLabels(workspaceId, request.labelIds());
            labels = replaceLabelAssignments(defect, workspaceId, validated);
            Set<UUID> beforeIds = before.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());
            Set<UUID> afterIds = labels.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());
            if (!beforeIds.equals(afterIds)) {
                recordLabelDiff(defect, actor, actorRole, before, labels);
                changed = true;
            }
        } else {
            labels = loadLabels(defectId, workspaceId);
        }

        Defect saved = defectRepository.saveAndFlush(defect);
        if (changed) {
            emitDefectEvent(DomainEventTypes.DEFECT_UPDATED, saved, actorUserId, actorRole, Map.of());
        }
        return toResponse(saved, workspaceId, labels);
    }

    @Transactional
    public DefectResponse assignDefect(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            AssignDefectRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);
        Defect defect = defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));

        ensureNotArchived(defect);
        verifyVersion(defect, request.version());

        boolean isAdmin = authorizationService.isQaAdmin(actorMembership);
        QaRole qaRole = actorMembership.getQaRole();
        String actorRole = authorizationService.effectiveQaRole(actorMembership);
        User actor = actorMembership.getUser();

        boolean wantsAssigneeChange = request.assigneeId() != null || request.clearAssignee();
        boolean wantsQaOwnerChange = request.qaOwnerId() != null || request.clearQaOwner();

        if (wantsAssigneeChange && !isAdmin && qaRole != QaRole.QA_LEAD && qaRole != QaRole.PROJECT_MANAGER) {
            throw new InsufficientWorkspaceRoleException(
                    "Only QA_LEAD, PROJECT_MANAGER, or workspace ADMIN can assign developer"
            );
        }
        if (wantsQaOwnerChange && !isAdmin && qaRole != QaRole.QA_LEAD) {
            throw new InsufficientWorkspaceRoleException(
                    "Only QA_LEAD or workspace ADMIN can assign QA owner"
            );
        }

        if (wantsAssigneeChange) {
            User oldAssignee = defect.getAssignee();
            User newAssignee = request.clearAssignee() ? null : resolveActiveWorkspaceUser(workspaceId, request.assigneeId(), "Assignee");
            UUID oldId = oldAssignee != null ? oldAssignee.getId() : null;
            UUID newId = newAssignee != null ? newAssignee.getId() : null;
            if (!Objects.equals(oldId, newId)) {
                defect.setAssignee(newAssignee);
                recordFieldChange(
                        defect, actor, actorRole, DefectActivityType.ASSIGNEE_CHANGED, "assigneeId",
                        oldId != null ? oldId.toString() : null,
                        newId != null ? newId.toString() : null
                );
                emitDefectEvent(DomainEventTypes.DEFECT_ASSIGNEE_CHANGED, defect, actorUserId, actorRole,
                        Map.of("fromAssigneeId", oldId != null ? oldId.toString() : "",
                                "toAssigneeId", newId != null ? newId.toString() : ""));
            }
        }

        if (wantsQaOwnerChange) {
            User oldOwner = defect.getQaOwner();
            User newOwner = request.clearQaOwner() ? null : resolveActiveWorkspaceUser(workspaceId, request.qaOwnerId(), "QA owner");
            UUID oldId = oldOwner != null ? oldOwner.getId() : null;
            UUID newId = newOwner != null ? newOwner.getId() : null;
            if (!Objects.equals(oldId, newId)) {
                defect.setQaOwner(newOwner);
                recordFieldChange(
                        defect, actor, actorRole, DefectActivityType.QA_OWNER_CHANGED, "qaOwnerId",
                        oldId != null ? oldId.toString() : null,
                        newId != null ? newId.toString() : null
                );
                emitDefectEvent(DomainEventTypes.DEFECT_QA_OWNER_CHANGED, defect, actorUserId, actorRole,
                        Map.of("fromQaOwnerId", oldId != null ? oldId.toString() : "",
                                "toQaOwnerId", newId != null ? newId.toString() : ""));
            }
        }

        Defect saved = defectRepository.saveAndFlush(defect);
        return toResponse(saved, workspaceId, loadLabels(defectId, workspaceId));
    }

    @Transactional
    public DefectResponse transitionDefect(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            DefectTransitionRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);

        Defect defect;
        Defect canonicalDuplicate = null;
        if (request.targetStatus() == DefectStatus.DUPLICATE && request.duplicateOfDefectId() != null) {
            if (defectId.equals(request.duplicateOfDefectId())) {
                throw new DefectConflictException("A defect cannot be marked as a duplicate of itself");
            }
            // Canonical UUID-ordered pessimistic write locks prevent deadlocks on concurrent A->B / B->A links.
            List<UUID> lockIds = List.of(defectId, request.duplicateOfDefectId());
            List<Defect> locked = defectRepository.findAllByIdInAndWorkspaceIdOrderByIdAscForUpdate(lockIds, workspaceId);
            if (locked.size() != 2) {
                throw new DefectNotFoundException("Defect or duplicate target not found in this workspace");
            }
            Defect first = locked.get(0);
            Defect second = locked.get(1);
            defect = first.getId().equals(defectId) ? first : second;
            canonicalDuplicate = first.getId().equals(request.duplicateOfDefectId()) ? first : second;
            if (!defect.getProject().getId().equals(projectId)) {
                throw new DefectNotFoundException("Defect not found");
            }
        } else {
            defect = defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                    .orElseThrow(() -> new DefectNotFoundException("Defect not found"));
        }

        ensureNotArchived(defect);
        verifyVersion(defect, request.version());
        transitionPolicy.validateTransition(defect, actorMembership, actorUserId, request);

        User actor = actorMembership.getUser();
        String actorRole = authorizationService.effectiveQaRole(actorMembership);
        DefectStatus fromStatus = defect.getStatus();
        DefectStatus targetStatus = request.targetStatus();
        Instant now = Instant.now();

        if (targetStatus == DefectStatus.DUPLICATE) {
            if (canonicalDuplicate == null) {
                throw new IllegalArgumentException("duplicateOfDefectId is required when marking a defect DUPLICATE");
            }
            if (canonicalDuplicate.isArchived()) {
                throw new DefectConflictException("Cannot link duplicate to an archived defect");
            }
            if (canonicalDuplicate.getStatus() == DefectStatus.DUPLICATE || canonicalDuplicate.getDuplicateOf() != null) {
                throw new DefectConflictException(
                        "Duplicate chains are not allowed; link directly to the canonical root defect"
                );
            }
            defect.setDuplicateOf(canonicalDuplicate);
            defect.setResolutionType(DefectResolutionType.DUPLICATE);
            defect.setResolutionNotes(request.resolutionNotes().trim());
            defectLinkRepository.deleteBySourceDefectIdAndLinkType(defect.getId(), DefectLinkType.DUPLICATE_OF);
            defectLinkRepository.save(new DefectLink(
                    defect, canonicalDuplicate, DefectLinkType.DUPLICATE_OF, actor, actor.getFullName()
            ));
        }

        if (fromStatus == DefectStatus.DUPLICATE && targetStatus == DefectStatus.REOPENED) {
            defect.setDuplicateOf(null);
            defectLinkRepository.deleteBySourceDefectIdAndLinkType(defect.getId(), DefectLinkType.DUPLICATE_OF);
            defect.setResolutionType(null);
        }

        if (targetStatus == DefectStatus.TRIAGED) {
            if (request.assigneeId() != null) {
                defect.setAssignee(resolveActiveWorkspaceUser(workspaceId, request.assigneeId(), "Assignee"));
            }
            if (request.qaOwnerId() != null) {
                defect.setQaOwner(resolveActiveWorkspaceUser(workspaceId, request.qaOwnerId(), "QA owner"));
            } else if (defect.getQaOwner() == null && actorMembership.getQaRole() == QaRole.QA_LEAD) {
                defect.setQaOwner(actor);
            }
            defect.setTriagedAt(now);
            if (fromStatus == DefectStatus.DEFERRED) {
                defect.setResolutionType(null);
            }
            defect.setProposedResolutionType(null);
            defect.setProposedResolutionBy(null);
        } else if (targetStatus == DefectStatus.IN_PROGRESS) {
            if (defect.getStartedAt() == null) {
                defect.setStartedAt(now);
            }
        } else if (targetStatus == DefectStatus.PENDING_QA_REVIEW) {
            defect.setProposedResolutionType(request.proposedResolutionType());
            defect.setProposedResolutionBy(actor);
            defect.setResolutionNotes(request.resolutionNotes().trim());
            defect.setReviewRequestedAt(now);
        } else if (targetStatus == DefectStatus.RESOLVED) {
            defect.setResolutionType(DefectResolutionType.FIXED);
            defect.setResolutionNotes(request.resolutionNotes().trim());
            defect.setFixedInBuild(request.fixedInBuild().trim());
            defect.setLastResolvedBy(actor);
            defect.setLastResolvedByNameSnapshot(actor.getFullName());
            defect.setResolvedAt(now);
            defect.setProposedResolutionType(null);
            defect.setProposedResolutionBy(null);
        } else if (targetStatus == DefectStatus.VERIFIED) {
            defect.setVerifiedBy(actor);
            defect.setVerifiedByNameSnapshot(actor.getFullName());
            defect.setVerifiedAt(now);
        } else if (targetStatus == DefectStatus.CLOSED) {
            defect.setClosedBy(actor);
            defect.setClosedByNameSnapshot(actor.getFullName());
            defect.setClosedAt(now);
        } else if (targetStatus == DefectStatus.REOPENED) {
            defect.setReopenCount(defect.getReopenCount() + 1);
            defect.setReopenReason(request.reason().trim());
            defect.setReopenedAt(now);
            defect.setProposedResolutionType(null);
            defect.setProposedResolutionBy(null);
            if (fromStatus == DefectStatus.NOT_A_BUG
                    || fromStatus == DefectStatus.CANNOT_REPRODUCE
                    || fromStatus == DefectStatus.DEFERRED) {
                defect.setResolutionType(null);
            }
        } else if (targetStatus == DefectStatus.NOT_A_BUG) {
            defect.setResolutionType(DefectResolutionType.NOT_A_BUG);
            if (request.resolutionNotes() != null && !request.resolutionNotes().isBlank()) {
                defect.setResolutionNotes(request.resolutionNotes().trim());
            }
            defect.setProposedResolutionType(null);
            defect.setProposedResolutionBy(null);
        } else if (targetStatus == DefectStatus.CANNOT_REPRODUCE) {
            defect.setResolutionType(DefectResolutionType.CANNOT_REPRODUCE);
            if (request.resolutionNotes() != null && !request.resolutionNotes().isBlank()) {
                defect.setResolutionNotes(request.resolutionNotes().trim());
            }
            defect.setProposedResolutionType(null);
            defect.setProposedResolutionBy(null);
        } else if (targetStatus == DefectStatus.DEFERRED) {
            defect.setResolutionType(DefectResolutionType.DEFERRED);
            defect.setResolutionNotes(request.resolutionNotes().trim());
        }

        defect.setStatus(targetStatus);
        Defect saved = defectRepository.saveAndFlush(defect);

        DefectActivityType activityType = resolveActivityType(fromStatus, targetStatus);
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("fromStatus", fromStatus.name());
        extra.put("toStatus", targetStatus.name());
        if (saved.getResolutionType() != null) {
            extra.put("resolutionType", saved.getResolutionType().name());
        }
        if (saved.getProposedResolutionType() != null) {
            extra.put("proposedResolutionType", saved.getProposedResolutionType().name());
        }
        if (saved.getFixedInBuild() != null) {
            extra.put("fixedInBuild", saved.getFixedInBuild());
        }
        extra.put("reopenCount", saved.getReopenCount());

        activityService.recordActivity(
                saved,
                actor,
                actorRole,
                activityType,
                "status",
                Map.of("status", fromStatus.name()),
                Map.of("status", targetStatus.name()),
                normalizeOptional(request.reason() != null ? request.reason() : request.resolutionNotes()),
                "changed status from " + fromStatus + " to " + targetStatus,
                extra
        );

        emitDefectEvent(DomainEventTypes.DEFECT_STATUS_CHANGED, saved, actorUserId, actorRole, extra);
        if (targetStatus == DefectStatus.DUPLICATE && canonicalDuplicate != null) {
            emitDefectEvent(
                    DomainEventTypes.DEFECT_DUPLICATED,
                    saved,
                    actorUserId,
                    actorRole,
                    Map.of("canonicalDefectId", canonicalDuplicate.getId().toString())
            );
        }

        return toResponse(saved, workspaceId, loadLabels(defectId, workspaceId));
    }

    @Transactional
    public DefectResponse archiveDefect(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            ArchiveDefectRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireQaAdmin(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);
        Defect defect = defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));

        verifyVersion(defect, request.version());
        if (defect.isArchived()) {
            return toResponse(defect, workspaceId, loadLabels(defectId, workspaceId));
        }

        User actor = actorMembership.getUser();
        String actorRole = authorizationService.effectiveQaRole(actorMembership);
        defect.setArchived(true);
        defect.setArchivedAt(Instant.now());
        defect.setArchivedBy(actor);
        defect.setArchivedByNameSnapshot(actor.getFullName());
        defect.setArchiveReason(normalizeOptional(request.reason()));

        Defect saved = defectRepository.saveAndFlush(defect);
        activityService.recordActivity(
                saved, actor, actorRole, DefectActivityType.DEFECT_ARCHIVED, "archived",
                Map.of("archived", false), Map.of("archived", true),
                defect.getArchiveReason(), "archived defect " + saved.getDefectKey(), Map.of()
        );
        emitDefectEvent(DomainEventTypes.DEFECT_ARCHIVED, saved, actorUserId, actorRole, Map.of());
        return toResponse(saved, workspaceId, loadLabels(defectId, workspaceId));
    }

    @Transactional
    public DefectResponse restoreDefect(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            ArchiveDefectRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireQaAdmin(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);
        Defect defect = defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));

        verifyVersion(defect, request.version());
        if (!defect.isArchived()) {
            return toResponse(defect, workspaceId, loadLabels(defectId, workspaceId));
        }

        User actor = actorMembership.getUser();
        String actorRole = authorizationService.effectiveQaRole(actorMembership);
        defect.setArchived(false);
        defect.setArchivedAt(null);
        defect.setArchivedBy(null);
        defect.setArchivedByNameSnapshot(null);
        defect.setArchiveReason(null);

        Defect saved = defectRepository.saveAndFlush(defect);
        activityService.recordActivity(
                saved, actor, actorRole, DefectActivityType.DEFECT_RESTORED, "archived",
                Map.of("archived", true), Map.of("archived", false),
                normalizeOptional(request.reason()), "restored defect " + saved.getDefectKey(), Map.of()
        );
        emitDefectEvent(DomainEventTypes.DEFECT_RESTORED, saved, actorUserId, actorRole, Map.of());
        return toResponse(saved, workspaceId, loadLabels(defectId, workspaceId));
    }

    @Transactional(readOnly = true)
    public List<DefectLinkResponse> listLinks(UUID workspaceId, UUID projectId, UUID defectId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyProjectInWorkspace(workspaceId, projectId);
        defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));

        List<DefectLink> all = new ArrayList<>();
        all.addAll(defectLinkRepository.findBySourceDefectId(defectId));
        all.addAll(defectLinkRepository.findByTargetDefectId(defectId));
        return all.stream().map(this::toLinkResponse).toList();
    }

    @Transactional
    public DefectLinkResponse createLink(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            CreateDefectLinkRequest request
    ) {
        WorkspaceMember actorMembership = authorizationService.requireQaRole(
                workspaceId, actorUserId, QaRole.QA, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER
        );
        if (request.linkType() == DefectLinkType.DUPLICATE_OF) {
            throw new DefectConflictException(
                    "DUPLICATE_OF links must be created through the DUPLICATE lifecycle transition"
            );
        }
        if (defectId.equals(request.targetDefectId())) {
            throw new DefectConflictException("A defect cannot be linked to itself");
        }

        List<Defect> locked = defectRepository.findAllByIdInAndWorkspaceIdOrderByIdAscForUpdate(
                List.of(defectId, request.targetDefectId()), workspaceId
        );
        if (locked.size() != 2) {
            throw new DefectNotFoundException("Defect or link target not found in this workspace");
        }
        Defect source = locked.get(0).getId().equals(defectId) ? locked.get(0) : locked.get(1);
        Defect target = locked.get(0).getId().equals(request.targetDefectId()) ? locked.get(0) : locked.get(1);
        if (!source.getProject().getId().equals(projectId)) {
            throw new DefectNotFoundException("Defect not found");
        }
        ensureNotArchived(source);

        DefectLink link = defectLinkRepository.saveAndFlush(new DefectLink(
                source, target, request.linkType(), actorMembership.getUser(), actorMembership.getUser().getFullName()
        ));
        activityService.recordActivity(
                source, actorMembership.getUser(), authorizationService.effectiveQaRole(actorMembership),
                DefectActivityType.DEFECT_LINKED, "links", null,
                Map.of("linkType", request.linkType().name(), "targetDefectKey", target.getDefectKey()),
                null, "linked defect " + target.getDefectKey() + " (" + request.linkType() + ")", Map.of()
        );
        return toLinkResponse(link);
    }

    @Transactional
    public void deleteLink(UUID workspaceId, UUID projectId, UUID defectId, UUID linkId, UUID actorUserId) {
        WorkspaceMember actorMembership = authorizationService.requireQaRole(
                workspaceId, actorUserId, QaRole.QA, QaRole.QA_LEAD, QaRole.PROJECT_MANAGER
        );
        verifyProjectInWorkspace(workspaceId, projectId);
        Defect defect = defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId)
                .orElseThrow(() -> new DefectNotFoundException("Defect not found"));

        DefectLink link = defectLinkRepository.findById(linkId)
                .filter(l -> l.getSourceDefect().getId().equals(defectId))
                .orElseThrow(() -> new DefectLinkNotFoundException("Defect link not found"));

        if (link.getLinkType() == DefectLinkType.DUPLICATE_OF) {
            throw new DefectConflictException(
                    "DUPLICATE_OF links must be cleared by reopening the duplicate defect"
            );
        }

        defectLinkRepository.delete(link);
        activityService.recordActivity(
                defect, actorMembership.getUser(), authorizationService.effectiveQaRole(actorMembership),
                DefectActivityType.DEFECT_UNLINKED, "links",
                Map.of("linkType", link.getLinkType().name(), "targetDefectKey", link.getTargetDefect().getDefectKey()),
                null, null, "removed link to " + link.getTargetDefect().getDefectKey(), Map.of()
        );
    }

    public static Specification<Defect> buildFilterSpec(
            UUID workspaceId,
            Set<UUID> projectIds,
            Set<DefectStatus> statuses,
            Set<DefectSeverity> severities,
            Set<DefectPriority> priorities,
            Set<DefectEnvironment> environments,
            Set<DefectResolutionType> resolutionTypes,
            Set<String> modules,
            Set<UUID> labelIds,
            UUID reporterId,
            UUID assigneeId,
            UUID qaOwnerId,
            Boolean unassigned,
            String foundInBuild,
            String fixedInBuild,
            Boolean isReopened,
            boolean includeArchived,
            Instant createdFrom,
            Instant createdTo,
            LocalDate dueBefore,
            String search
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("workspace").get("id"), workspaceId));
            if (!includeArchived) {
                predicates.add(cb.isFalse(root.get("archived")));
            }
            if (notEmpty(projectIds)) {
                predicates.add(root.get("project").get("id").in(projectIds));
            }
            if (notEmpty(statuses)) {
                predicates.add(root.get("status").in(statuses));
            }
            if (notEmpty(severities)) {
                predicates.add(root.get("severity").in(severities));
            }
            if (notEmpty(priorities)) {
                predicates.add(root.get("priority").in(priorities));
            }
            if (notEmpty(environments)) {
                predicates.add(root.get("environment").in(environments));
            }
            if (notEmpty(resolutionTypes)) {
                predicates.add(root.get("resolutionType").in(resolutionTypes));
            }
            if (notEmpty(modules)) {
                predicates.add(root.get("module").in(modules));
            }
            if (reporterId != null) {
                predicates.add(cb.equal(root.get("reporter").get("id"), reporterId));
            }
            if (Boolean.TRUE.equals(unassigned)) {
                predicates.add(cb.isNull(root.get("assignee")));
            } else if (assigneeId != null) {
                predicates.add(cb.equal(root.get("assignee").get("id"), assigneeId));
            }
            if (qaOwnerId != null) {
                predicates.add(cb.equal(root.get("qaOwner").get("id"), qaOwnerId));
            }
            if (foundInBuild != null && !foundInBuild.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("foundInBuild")), foundInBuild.trim().toLowerCase(Locale.ROOT)));
            }
            if (fixedInBuild != null && !fixedInBuild.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("fixedInBuild")), fixedInBuild.trim().toLowerCase(Locale.ROOT)));
            }
            if (Boolean.TRUE.equals(isReopened)) {
                predicates.add(cb.greaterThan(root.get("reopenCount"), 0));
            } else if (Boolean.FALSE.equals(isReopened)) {
                predicates.add(cb.equal(root.get("reopenCount"), 0));
            }
            if (createdFrom != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), createdFrom));
            }
            if (createdTo != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), createdTo));
            }
            if (dueBefore != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("dueDate"), dueBefore));
            }
            if (notEmpty(labelIds) && query != null) {
                Subquery<UUID> sub = query.subquery(UUID.class);
                Root<DefectLabelAssignment> assignment = sub.from(DefectLabelAssignment.class);
                sub.select(assignment.get("id").get("defectId"))
                        .where(
                                cb.equal(assignment.get("id").get("defectId"), root.get("id")),
                                assignment.get("id").get("labelId").in(labelIds)
                        );
                predicates.add(cb.exists(sub));
            }
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("defectKey")), pattern),
                        cb.like(cb.lower(root.get("title")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("module"), "")), pattern),
                        cb.like(cb.lower(root.get("foundInBuild")), pattern)
                ));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private void emitDefectEvent(
            String eventType,
            Defect defect,
            UUID actorUserId,
            String actorRole,
            Map<String, Object> extras
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("defectId", defect.getId().toString());
        payload.put("workspaceId", defect.getWorkspace().getId().toString());
        payload.put("projectId", defect.getProject().getId().toString());
        payload.put("defectKey", defect.getDefectKey());
        payload.put("status", defect.getStatus().name());
        payload.put("severity", defect.getSeverity().name());
        payload.put("priority", defect.getPriority().name());
        payload.put("assigneeId", defect.getAssignee() != null ? defect.getAssignee().getId().toString() : null);
        payload.put("qaOwnerId", defect.getQaOwner() != null ? defect.getQaOwner().getId().toString() : null);
        payload.put("archived", defect.isArchived());
        payload.put("reopenCount", defect.getReopenCount());
        payload.put("changedByUserId", actorUserId.toString());
        payload.put("actorQaRole", actorRole);
        payload.putAll(extras);
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_DEFECT,
                defect.getId(),
                eventType,
                payload
        );
    }

    private DefectActivityType resolveActivityType(DefectStatus from, DefectStatus to) {
        return switch (to) {
            case PENDING_QA_REVIEW -> DefectActivityType.REVIEW_REQUESTED;
            case RESOLVED -> DefectActivityType.DEFECT_RESOLVED;
            case VERIFIED -> DefectActivityType.DEFECT_VERIFIED;
            case CLOSED -> DefectActivityType.DEFECT_CLOSED;
            case REOPENED -> from == DefectStatus.PENDING_QA_REVIEW
                    ? DefectActivityType.REVIEW_REJECTED
                    : DefectActivityType.DEFECT_REOPENED;
            case NOT_A_BUG, CANNOT_REPRODUCE -> from == DefectStatus.PENDING_QA_REVIEW
                    ? DefectActivityType.REVIEW_CONFIRMED
                    : DefectActivityType.STATUS_CHANGED;
            default -> DefectActivityType.STATUS_CHANGED;
        };
    }

    private void recordFieldChange(
            Defect defect, User actor, String actorRole, DefectActivityType type,
            String fieldName, Object prev, Object next
    ) {
        activityService.recordActivity(
                defect, actor, actorRole, type, fieldName,
                prev != null ? Map.of("value", prev) : null,
                next != null ? Map.of("value", next) : null,
                null, "updated " + fieldName, Map.of()
        );
    }

    private void recordLabelDiff(
            Defect defect, User actor, String actorRole,
            List<IssueLabelResponse> before, List<IssueLabelResponse> after
    ) {
        Set<UUID> beforeIds = before.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());
        Set<UUID> afterIds = after.stream().map(IssueLabelResponse::id).collect(Collectors.toSet());
        for (IssueLabelResponse l : after) {
            if (!beforeIds.contains(l.id())) {
                activityService.recordActivity(
                        defect, actor, actorRole, DefectActivityType.LABEL_ADDED, "labels",
                        null, Map.of("labelId", l.id().toString(), "labelName", l.name()),
                        null, "added label " + l.name(), Map.of()
                );
            }
        }
        for (IssueLabelResponse l : before) {
            if (!afterIds.contains(l.id())) {
                activityService.recordActivity(
                        defect, actor, actorRole, DefectActivityType.LABEL_REMOVED, "labels",
                        Map.of("labelId", l.id().toString(), "labelName", l.name()), null,
                        null, "removed label " + l.name(), Map.of()
                );
            }
        }
    }

    private void verifyProjectInWorkspace(UUID workspaceId, UUID projectId) {
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
    }

    private void verifyVersion(Defect defect, Long expectedVersion) {
        if (expectedVersion == null || defect.getVersion() != expectedVersion) {
            throw new DefectVersionConflictException(
                    "Defect version conflict; reload and retry with the latest version",
                    defect.getVersion()
            );
        }
    }

    private void ensureNotArchived(Defect defect) {
        if (defect.isArchived()) {
            throw new DefectConflictException("Archived defects cannot be modified; restore the defect first");
        }
    }

    private User resolveActiveWorkspaceUser(UUID workspaceId, UUID userId, String label) {
        WorkspaceMember member = workspaceMemberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId)
                .orElseThrow(() -> new InvalidDefectReferenceException(
                        label + " must be an active member of this workspace"
                ));
        if (!member.getUser().isActive()) {
            throw new InvalidDefectReferenceException(label + " must be an active member of this workspace");
        }
        return member.getUser();
    }

    private Issue resolveWorkspaceIssue(UUID workspaceId, UUID issueId) {
        if (issueId == null) {
            return null;
        }
        Issue issue = issueRepository.findById(issueId)
                .orElseThrow(() -> new InvalidDefectReferenceException("Linked issue not found"));
        if (!issue.getProject().getWorkspace().getId().equals(workspaceId)) {
            throw new InvalidDefectReferenceException("Linked issue must belong to this workspace");
        }
        return issue;
    }

    private List<IssueLabel> resolveWorkspaceLabels(UUID workspaceId, List<UUID> labelIds) {
        if (labelIds == null || labelIds.isEmpty()) {
            return List.of();
        }
        Set<UUID> unique = new LinkedHashSet<>(labelIds);
        List<IssueLabel> found = issueLabelRepository.findByWorkspaceIdAndIdIn(workspaceId, unique);
        if (found.size() != unique.size()) {
            throw new InvalidDefectReferenceException("One or more labels do not belong to this workspace");
        }
        return found;
    }

    private List<IssueLabelResponse> replaceLabelAssignments(Defect defect, UUID workspaceId, List<IssueLabel> labels) {
        labelAssignmentRepository.deleteByIdDefectId(defect.getId());
        labelAssignmentRepository.flush();
        if (labels.isEmpty()) {
            return List.of();
        }
        List<DefectLabelAssignment> rows = labels.stream()
                .map(label -> new DefectLabelAssignment(defect, label))
                .toList();
        labelAssignmentRepository.saveAllAndFlush(rows);
        return labels.stream().map(l -> IssueLabelService.toResponse(l, workspaceId)).toList();
    }

    private List<IssueLabelResponse> loadLabels(UUID defectId, UUID workspaceId) {
        return labelAssignmentRepository.findByIdDefectId(defectId).stream()
                .map(a -> IssueLabelService.toResponse(a.getLabel(), workspaceId))
                .toList();
    }

    private Map<UUID, List<IssueLabelResponse>> loadLabelsBatch(List<UUID> defectIds, UUID workspaceId) {
        if (defectIds.isEmpty()) {
            return Map.of();
        }
        return labelAssignmentRepository.findByIdDefectIdIn(defectIds).stream()
                .collect(Collectors.groupingBy(
                        a -> a.getId().getDefectId(),
                        Collectors.mapping(
                                a -> IssueLabelService.toResponse(a.getLabel(), workspaceId),
                                Collectors.toList()
                        )
                ));
    }

    private Pageable sanitizePageable(Pageable pageable) {
        int safeSize = Math.min(Math.max(pageable.getPageSize(), 1), MAX_PAGE_SIZE);
        int safePage = Math.max(pageable.getPageNumber(), 0);
        List<Sort.Order> safeOrders = new ArrayList<>();
        for (Sort.Order order : pageable.getSort()) {
            String mapped = SORT_ALLOWLIST.get(order.getProperty());
            if (mapped != null) {
                safeOrders.add(new Sort.Order(order.getDirection(), mapped));
            }
        }
        Sort safeSort = safeOrders.isEmpty()
                ? Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
                : Sort.by(safeOrders);
        return PageRequest.of(safePage, safeSize, safeSort);
    }

    private DefectResponse toResponse(Defect d, UUID workspaceId, List<IssueLabelResponse> labels) {
        return new DefectResponse(
                d.getId(),
                workspaceId,
                d.getProject().getId(),
                d.getDefectKey(),
                d.getTitle(),
                d.getDescription(),
                d.getModule(),
                d.getEnvironment(),
                d.getEnvironmentDetails(),
                d.getFoundInBuild(),
                d.getFixedInBuild(),
                d.getStepsToReproduce(),
                d.getExpectedResult(),
                d.getActualResult(),
                d.getSeverity(),
                d.getPriority(),
                d.getStatus(),
                d.getResolutionType(),
                d.getProposedResolutionType(),
                d.getResolutionNotes(),
                d.getReopenReason(),
                d.getReopenCount(),
                d.getReporter() != null ? d.getReporter().getId() : null,
                d.getReporterNameSnapshot(),
                d.getAssignee() != null ? d.getAssignee().getId() : null,
                d.getQaOwner() != null ? d.getQaOwner().getId() : null,
                d.getLastResolvedBy() != null ? d.getLastResolvedBy().getId() : null,
                d.getLastResolvedByNameSnapshot(),
                d.getProposedResolutionBy() != null ? d.getProposedResolutionBy().getId() : null,
                d.getVerifiedBy() != null ? d.getVerifiedBy().getId() : null,
                d.getVerifiedByNameSnapshot(),
                d.getClosedBy() != null ? d.getClosedBy().getId() : null,
                d.getClosedByNameSnapshot(),
                d.getDuplicateOf() != null ? d.getDuplicateOf().getId() : null,
                d.getDuplicateOf() != null ? d.getDuplicateOf().getDefectKey() : null,
                d.getLinkedIssue() != null ? d.getLinkedIssue().getId() : null,
                d.getLinkedIssue() != null ? d.getLinkedIssue().getIssueKey() : null,
                d.getDueDate(),
                d.isArchived(),
                d.getArchivedAt(),
                d.getArchivedBy() != null ? d.getArchivedBy().getId() : null,
                d.getArchiveReason(),
                d.getTriagedAt(),
                d.getStartedAt(),
                d.getReviewRequestedAt(),
                d.getResolvedAt(),
                d.getVerifiedAt(),
                d.getClosedAt(),
                d.getReopenedAt(),
                d.getVersion(),
                labels,
                d.getCreatedAt(),
                d.getUpdatedAt()
        );
    }

    private DefectLinkResponse toLinkResponse(DefectLink l) {
        return new DefectLinkResponse(
                l.getId(),
                l.getSourceDefect().getId(),
                l.getSourceDefect().getDefectKey(),
                l.getTargetDefect().getId(),
                l.getTargetDefect().getDefectKey(),
                l.getLinkType(),
                l.getCreatedBy() != null ? l.getCreatedBy().getId() : null,
                l.getCreatedByNameSnapshot(),
                l.getCreatedAt()
        );
    }

    private String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean notEmpty(Collection<?> c) {
        return c != null && !c.isEmpty();
    }
}
