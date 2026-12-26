package com.devpulse.backend.project.service;

import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.defect.service.DefectConflictException;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.dto.CreateProjectRequest;
import com.devpulse.backend.project.dto.ProjectPageResponse;
import com.devpulse.backend.project.dto.ProjectResponse;
import com.devpulse.backend.project.dto.UpdateProjectRequest;
import com.devpulse.backend.project.dto.UpdateProjectStatusRequest;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service implementing workspace-scoped project lifecycle and RBAC enforcement.
 */
@Service
public class ProjectService {

    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final OutboxEventService outboxEventService;
    private final IssueAttachmentRepository issueAttachmentRepository;
    private final StorageCleanupTaskRepository storageCleanupTaskRepository;
    private final DefectRepository defectRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public ProjectService(
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService,
            OutboxEventService outboxEventService,
            IssueAttachmentRepository issueAttachmentRepository,
            StorageCleanupTaskRepository storageCleanupTaskRepository,
            DefectRepository defectRepository
    ) {
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.outboxEventService = outboxEventService;
        this.issueAttachmentRepository = issueAttachmentRepository;
        this.storageCleanupTaskRepository = storageCleanupTaskRepository;
        this.defectRepository = defectRepository;
    }

    public ProjectService(
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService,
            OutboxEventService outboxEventService,
            IssueAttachmentRepository issueAttachmentRepository,
            StorageCleanupTaskRepository storageCleanupTaskRepository
    ) {
        this(
                projectRepository,
                authorizationService,
                outboxEventService,
                issueAttachmentRepository,
                storageCleanupTaskRepository,
                null
        );
    }

    @Transactional
    public ProjectResponse createProject(UUID workspaceId, UUID actorUserId, CreateProjectRequest request) {
        WorkspaceMember membership = authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        );

        String normalizedKey = request.projectKey().trim().toUpperCase(Locale.ROOT);
        if (projectRepository.existsByWorkspaceIdAndProjectKey(workspaceId, normalizedKey)) {
            throw new DuplicateProjectKeyException("Project key already exists in this workspace");
        }

        Project project = new Project(
                membership.getWorkspace(),
                request.name().trim(),
                normalizedKey,
                normalizeDescription(request.description()),
                ProjectStatus.PLANNED,
                membership.getUser()
        );

        try {
            Project saved = projectRepository.saveAndFlush(project);
            Map<String, Object> eventPayload = new LinkedHashMap<>();
            eventPayload.put("projectId", saved.getId().toString());
            eventPayload.put("workspaceId", workspaceId.toString());
            eventPayload.put("name", saved.getName());
            eventPayload.put("projectKey", saved.getProjectKey());
            eventPayload.put("status", saved.getStatus().name());
            eventPayload.put("createdByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_PROJECT,
                    saved.getId(),
                    DomainEventTypes.PROJECT_CREATED,
                    eventPayload
            );
            return toResponse(saved, workspaceId);
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateProjectKeyException("Project key already exists in this workspace");
        }
    }

    @Transactional(readOnly = true)
    public ProjectPageResponse listProjects(UUID workspaceId, UUID actorUserId, Pageable pageable) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        Page<Project> page = projectRepository.findByWorkspaceId(workspaceId, pageable);
        return new ProjectPageResponse(
                page.getContent().stream().map(p -> toResponse(p, workspaceId)).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    @Transactional(readOnly = true)
    public ProjectResponse getProject(UUID workspaceId, UUID projectId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        Project project = projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));
        return toResponse(project, workspaceId);
    }

    @Transactional
    public ProjectResponse updateProject(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            UpdateProjectRequest request
    ) {
        authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        );

        Project project = projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));

        boolean changed = false;
        if (request.name() != null) {
            String trimmedName = request.name().trim();
            if (trimmedName.length() < 2) {
                throw new IllegalArgumentException("Project name must be between 2 and 150 characters");
            }
            if (!Objects.equals(project.getName(), trimmedName)) {
                project.setName(trimmedName);
                changed = true;
            }
        }

        if (request.description() != null) {
            String normalized = normalizeDescription(request.description());
            if (!Objects.equals(project.getDescription(), normalized)) {
                project.setDescription(normalized);
                changed = true;
            }
        }

        Project saved = projectRepository.saveAndFlush(project);
        if (changed) {
            Map<String, Object> eventPayload = new LinkedHashMap<>();
            eventPayload.put("projectId", saved.getId().toString());
            eventPayload.put("workspaceId", workspaceId.toString());
            eventPayload.put("name", saved.getName());
            eventPayload.put("projectKey", saved.getProjectKey());
            eventPayload.put("updatedByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_PROJECT,
                    saved.getId(),
                    DomainEventTypes.PROJECT_UPDATED,
                    eventPayload
            );
        }
        return toResponse(saved, workspaceId);
    }

    @Transactional
    public ProjectResponse updateProjectStatus(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            UpdateProjectStatusRequest request
    ) {
        authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        );

        Project project = projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));

        if (project.getStatus() != request.status()) {
            ProjectStatus previousStatus = project.getStatus();
            project.setStatus(request.status());
            project = projectRepository.saveAndFlush(project);

            Map<String, Object> eventPayload = new LinkedHashMap<>();
            eventPayload.put("projectId", project.getId().toString());
            eventPayload.put("workspaceId", workspaceId.toString());
            eventPayload.put("projectKey", project.getProjectKey());
            eventPayload.put("fromStatus", previousStatus.name());
            eventPayload.put("toStatus", project.getStatus().name());
            eventPayload.put("changedByUserId", actorUserId.toString());
            outboxEventService.recordEvent(
                    DomainEventTypes.AGGREGATE_PROJECT,
                    project.getId(),
                    DomainEventTypes.PROJECT_STATUS_CHANGED,
                    eventPayload
            );
        }

        return toResponse(project, workspaceId);
    }

    @Transactional
    public void deleteProject(UUID workspaceId, UUID projectId, UUID actorUserId) {
        authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        );

        Project project = projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));

        if (defectRepository != null && defectRepository.existsByProjectId(projectId)) {
            throw new DefectConflictException(
                    "Cannot delete project containing defect history; archive defects instead"
            );
        }

        List<String> attachmentStorageKeys = issueAttachmentRepository.findStorageKeysByProjectId(projectId);
        if (!attachmentStorageKeys.isEmpty()) {
            Set<String> uniqueStorageKeys = attachmentStorageKeys.stream()
                    .filter(key -> key != null && !key.isBlank())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            Instant now = Instant.now();
            for (String storageKey : uniqueStorageKeys) {
                storageCleanupTaskRepository.insertIgnoreConflict(workspaceId, projectId, storageKey, now);
            }
        }

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("projectId", project.getId().toString());
        eventPayload.put("workspaceId", workspaceId.toString());
        eventPayload.put("projectKey", project.getProjectKey());
        eventPayload.put("name", project.getName());
        eventPayload.put("deletedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_PROJECT,
                project.getId(),
                DomainEventTypes.PROJECT_DELETED,
                eventPayload
        );

        projectRepository.delete(project);
    }

    private String normalizeDescription(String description) {
        if (description == null) {
            return null;
        }
        String trimmed = description.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private ProjectResponse toResponse(Project project, UUID workspaceId) {
        return new ProjectResponse(
                project.getId(),
                workspaceId,
                project.getName(),
                project.getProjectKey(),
                project.getDescription(),
                project.getStatus(),
                project.getCreatedBy() != null ? project.getCreatedBy().getId() : null,
                project.getCreatedAt(),
                project.getUpdatedAt()
        );
    }
}
