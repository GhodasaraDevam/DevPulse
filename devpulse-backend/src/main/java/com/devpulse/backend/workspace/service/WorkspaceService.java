package com.devpulse.backend.workspace.service;

import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.defect.service.DefectConflictException;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository.WorkspaceAttachmentStorageKey;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.dto.AddWorkspaceMemberRequest;
import com.devpulse.backend.workspace.dto.CreateWorkspaceRequest;
import com.devpulse.backend.workspace.dto.UpdateWorkspaceMemberQaRoleRequest;
import com.devpulse.backend.workspace.dto.UpdateWorkspaceMemberRoleRequest;
import com.devpulse.backend.workspace.dto.UpdateWorkspaceRequest;
import com.devpulse.backend.workspace.dto.WorkspaceMemberResponse;
import com.devpulse.backend.workspace.dto.WorkspaceResponse;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Service implementing workspace lifecycle, membership management, slug uniqueness, and RBAC.
 */
@Service
public class WorkspaceService {

    private static final int MAX_SLUG_ATTEMPTS = 5;
    private static final int MAX_BASE_SLUG_LENGTH = 85;

    private final WorkspaceRepository workspaceRepository;
    private final WorkspaceMemberRepository workspaceMemberRepository;
    private final UserRepository userRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final OutboxEventService outboxEventService;
    private final TransactionTemplate transactionTemplate;
    private final IssueAttachmentRepository issueAttachmentRepository;
    private final StorageCleanupTaskRepository storageCleanupTaskRepository;
    private final ProjectRepository projectRepository;
    private final DefectRepository defectRepository;

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceService(
            WorkspaceRepository workspaceRepository,
            WorkspaceMemberRepository workspaceMemberRepository,
            UserRepository userRepository,
            WorkspaceAuthorizationService authorizationService,
            OutboxEventService outboxEventService,
            PlatformTransactionManager transactionManager,
            IssueAttachmentRepository issueAttachmentRepository,
            StorageCleanupTaskRepository storageCleanupTaskRepository,
            ProjectRepository projectRepository,
            DefectRepository defectRepository
    ) {
        this.workspaceRepository = workspaceRepository;
        this.workspaceMemberRepository = workspaceMemberRepository;
        this.userRepository = userRepository;
        this.authorizationService = authorizationService;
        this.outboxEventService = outboxEventService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.issueAttachmentRepository = issueAttachmentRepository;
        this.storageCleanupTaskRepository = storageCleanupTaskRepository;
        this.projectRepository = projectRepository;
        this.defectRepository = defectRepository;
    }

    public WorkspaceService(
            WorkspaceRepository workspaceRepository,
            WorkspaceMemberRepository workspaceMemberRepository,
            UserRepository userRepository,
            WorkspaceAuthorizationService authorizationService,
            OutboxEventService outboxEventService,
            PlatformTransactionManager transactionManager,
            IssueAttachmentRepository issueAttachmentRepository,
            StorageCleanupTaskRepository storageCleanupTaskRepository,
            ProjectRepository projectRepository
    ) {
        this(
                workspaceRepository,
                workspaceMemberRepository,
                userRepository,
                authorizationService,
                outboxEventService,
                transactionManager,
                issueAttachmentRepository,
                storageCleanupTaskRepository,
                projectRepository,
                null
        );
    }

    public WorkspaceResponse createWorkspace(UUID creatorId, CreateWorkspaceRequest request) {
        String trimmedName = request.name().trim();
        String description = normalizeDescription(request.description());

        for (int attempt = 0; attempt < MAX_SLUG_ATTEMPTS; attempt++) {
            final int currentAttempt = attempt;
            try {
                return transactionTemplate.execute(status -> {
                    User creator = userRepository.findById(creatorId)
                            .filter(User::isActive)
                            .orElseThrow(() -> new UserNotFoundException("User not found"));

                    String slug = generateUniqueSlug(trimmedName, null, currentAttempt > 0);
                    Workspace workspace = new Workspace(trimmedName, slug, description, creator);
                    Workspace savedWorkspace = workspaceRepository.save(workspace);

                    WorkspaceMember creatorMembership = new WorkspaceMember(
                            savedWorkspace,
                            creator,
                            WorkspaceRole.ADMIN
                    );
                    workspaceMemberRepository.save(creatorMembership);

                    workspaceRepository.flush();
                    workspaceMemberRepository.flush();

                    Map<String, Object> eventPayload = new LinkedHashMap<>();
                    eventPayload.put("workspaceId", savedWorkspace.getId().toString());
                    eventPayload.put("name", savedWorkspace.getName());
                    eventPayload.put("slug", savedWorkspace.getSlug());
                    eventPayload.put("createdByUserId", creator.getId().toString());
                    outboxEventService.recordEvent(
                            DomainEventTypes.AGGREGATE_WORKSPACE,
                            savedWorkspace.getId(),
                            DomainEventTypes.WORKSPACE_CREATED,
                            eventPayload
                    );

                    return toWorkspaceResponse(savedWorkspace, WorkspaceRole.ADMIN);
                });
            } catch (DataIntegrityViolationException ex) {
                if (attempt == MAX_SLUG_ATTEMPTS - 1) {
                    throw ex;
                }
            }
        }
        throw new IllegalStateException("Failed to create workspace with a unique slug");
    }

    @Transactional(readOnly = true)
    public List<WorkspaceResponse> listWorkspaces(UUID userId) {
        return workspaceMemberRepository.findByIdUserId(userId).stream()
                .map(member -> toWorkspaceResponse(member.getWorkspace(), member.getRole()))
                .toList();
    }

    @Transactional(readOnly = true)
    public WorkspaceResponse getWorkspace(UUID workspaceId, UUID userId) {
        WorkspaceMember membership = authorizationService.requireMembership(workspaceId, userId);
        return toWorkspaceResponse(membership.getWorkspace(), membership.getRole());
    }

    public WorkspaceResponse updateWorkspace(UUID workspaceId, UUID actorUserId, UpdateWorkspaceRequest request) {
        String trimmedName = request.name().trim();
        String description = normalizeDescription(request.description());

        for (int attempt = 0; attempt < MAX_SLUG_ATTEMPTS; attempt++) {
            final int currentAttempt = attempt;
            try {
                return transactionTemplate.execute(status -> {
                    authorizationService.requireAdmin(workspaceId, actorUserId);

                    Workspace workspace = workspaceRepository.findByIdForUpdate(workspaceId)
                            .orElseThrow(() -> new WorkspaceNotFoundException("Workspace not found"));

                    boolean changed = !Objects.equals(workspace.getName(), trimmedName)
                            || !Objects.equals(workspace.getDescription(), description);

                    if (!workspace.getName().equals(trimmedName)) {
                        String newSlug = generateUniqueSlug(trimmedName, workspaceId, currentAttempt > 0);
                        workspace.setSlug(newSlug);
                    }

                    workspace.setName(trimmedName);
                    workspace.setDescription(description);
                    Workspace saved = workspaceRepository.saveAndFlush(workspace);

                    if (changed) {
                        Map<String, Object> eventPayload = new LinkedHashMap<>();
                        eventPayload.put("workspaceId", saved.getId().toString());
                        eventPayload.put("name", saved.getName());
                        eventPayload.put("slug", saved.getSlug());
                        eventPayload.put("updatedByUserId", actorUserId.toString());
                        outboxEventService.recordEvent(
                                DomainEventTypes.AGGREGATE_WORKSPACE,
                                saved.getId(),
                                DomainEventTypes.WORKSPACE_UPDATED,
                                eventPayload
                        );
                    }

                    return toWorkspaceResponse(saved, WorkspaceRole.ADMIN);
                });
            } catch (DataIntegrityViolationException ex) {
                if (attempt == MAX_SLUG_ATTEMPTS - 1) {
                    throw ex;
                }
            }
        }
        throw new IllegalStateException("Failed to update workspace with a unique slug");
    }

    @Transactional
    public void deleteWorkspace(UUID workspaceId, UUID actorUserId) {
        authorizationService.requireAdmin(workspaceId, actorUserId);
        Workspace workspace = workspaceRepository.findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new WorkspaceNotFoundException("Workspace not found"));

        // Lock order: Workspace -> Projects (ascending id) to serialize with upload/issue/project paths without deadlock.
        projectRepository.findAllByWorkspaceIdOrderByIdAscForUpdate(workspaceId);

        if (defectRepository != null && defectRepository.existsByWorkspaceId(workspaceId)) {
            throw new DefectConflictException(
                    "Cannot delete workspace containing defect history; archive defects instead"
            );
        }

        List<WorkspaceAttachmentStorageKey> attachmentKeys =
                issueAttachmentRepository.findStorageKeysByWorkspaceId(workspaceId);
        if (!attachmentKeys.isEmpty()) {
            Map<String, UUID> uniqueKeysToProject = new LinkedHashMap<>();
            for (WorkspaceAttachmentStorageKey item : attachmentKeys) {
                if (item != null
                        && item.getProjectId() != null
                        && item.getStorageKey() != null
                        && !item.getStorageKey().isBlank()) {
                    uniqueKeysToProject.putIfAbsent(item.getStorageKey(), item.getProjectId());
                }
            }
            Instant now = Instant.now();
            for (Map.Entry<String, UUID> entry : uniqueKeysToProject.entrySet()) {
                storageCleanupTaskRepository.insertIgnoreConflict(
                        workspaceId,
                        entry.getValue(),
                        entry.getKey(),
                        now
                );
            }
        }

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("workspaceId", workspace.getId().toString());
        eventPayload.put("name", workspace.getName());
        eventPayload.put("slug", workspace.getSlug());
        eventPayload.put("deletedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_WORKSPACE,
                workspace.getId(),
                DomainEventTypes.WORKSPACE_DELETED,
                eventPayload
        );

        workspaceRepository.delete(workspace);
    }

    @Transactional(readOnly = true)
    public List<WorkspaceMemberResponse> listMembers(UUID workspaceId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        return workspaceMemberRepository.findByIdWorkspaceId(workspaceId).stream()
                .map(this::toMemberResponse)
                .toList();
    }

    @Transactional
    public WorkspaceMemberResponse addMember(UUID workspaceId, UUID actorUserId, AddWorkspaceMemberRequest request) {
        WorkspaceMember actorMembership = authorizationService.requireAdmin(workspaceId, actorUserId);

        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        User targetUser = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .filter(User::isActive)
                .orElseThrow(() -> new UserNotFoundException("User not found"));

        if (workspaceMemberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, targetUser.getId()).isPresent()) {
            throw new DuplicateWorkspaceMemberException("User is already a member of this workspace");
        }

        WorkspaceMember member = new WorkspaceMember(
                actorMembership.getWorkspace(),
                targetUser,
                request.role()
        );
        WorkspaceMember saved = workspaceMemberRepository.save(member);
        return toMemberResponse(saved);
    }

    @Transactional
    public WorkspaceMemberResponse updateMemberRole(
            UUID workspaceId,
            UUID actorUserId,
            UUID targetUserId,
            UpdateWorkspaceMemberRoleRequest request
    ) {
        authorizationService.requireAdmin(workspaceId, actorUserId);

        // Lock workspace row to serialize concurrent admin demotions/removals
        workspaceRepository.findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new WorkspaceNotFoundException("Workspace not found"));

        WorkspaceMember targetMember = workspaceMemberRepository
                .findByIdWorkspaceIdAndIdUserId(workspaceId, targetUserId)
                .orElseThrow(() -> new WorkspaceMemberNotFoundException("Workspace member not found"));

        if (targetMember.getRole() == WorkspaceRole.ADMIN && request.role() != WorkspaceRole.ADMIN) {
            long adminCount = workspaceMemberRepository.countByIdWorkspaceIdAndRole(workspaceId, WorkspaceRole.ADMIN);
            if (adminCount <= 1) {
                throw new FinalAdminException("Cannot demote the final workspace admin");
            }
        }

        if (targetMember.getRole() != request.role()) {
            targetMember.setRole(request.role());
            targetMember = workspaceMemberRepository.save(targetMember);
        }

        return toMemberResponse(targetMember);
    }

    @Transactional
    public WorkspaceMemberResponse updateMemberQaRole(
            UUID workspaceId,
            UUID actorUserId,
            UUID targetUserId,
            UpdateWorkspaceMemberQaRoleRequest request
    ) {
        authorizationService.requireAdmin(workspaceId, actorUserId);

        WorkspaceMember targetMember = workspaceMemberRepository
                .findByIdWorkspaceIdAndIdUserId(workspaceId, targetUserId)
                .orElseThrow(() -> new WorkspaceMemberNotFoundException("Workspace member not found"));

        if (targetMember.getQaRole() != request.qaRole()) {
            targetMember.setQaRole(request.qaRole());
            targetMember = workspaceMemberRepository.save(targetMember);
        }

        return toMemberResponse(targetMember);
    }

    @Transactional
    public void removeMember(UUID workspaceId, UUID actorUserId, UUID targetUserId) {
        authorizationService.requireAdmin(workspaceId, actorUserId);

        // Lock workspace row to serialize concurrent admin demotions/removals
        workspaceRepository.findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new WorkspaceNotFoundException("Workspace not found"));

        WorkspaceMember targetMember = workspaceMemberRepository
                .findByIdWorkspaceIdAndIdUserId(workspaceId, targetUserId)
                .orElseThrow(() -> new WorkspaceMemberNotFoundException("Workspace member not found"));

        if (targetMember.getRole() == WorkspaceRole.ADMIN) {
            long adminCount = workspaceMemberRepository.countByIdWorkspaceIdAndRole(workspaceId, WorkspaceRole.ADMIN);
            if (adminCount <= 1) {
                throw new FinalAdminException("Cannot remove the final workspace admin");
            }
        }

        workspaceMemberRepository.delete(targetMember);
    }

    private String generateUniqueSlug(String name, UUID excludeWorkspaceId, boolean forceSuffix) {
        String base = slugify(name);
        if (!forceSuffix && !isSlugTaken(base, excludeWorkspaceId)) {
            return base;
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        String candidate = base + "-" + suffix;
        while (isSlugTaken(candidate, excludeWorkspaceId)) {
            suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
            candidate = base + "-" + suffix;
        }
        return candidate;
    }

    private boolean isSlugTaken(String slug, UUID excludeWorkspaceId) {
        return excludeWorkspaceId == null
                ? workspaceRepository.existsBySlug(slug)
                : workspaceRepository.existsBySlugAndIdNot(slug, excludeWorkspaceId);
    }

    private String slugify(String name) {
        String slug = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) {
            slug = "workspace";
        }
        if (slug.length() > MAX_BASE_SLUG_LENGTH) {
            slug = slug.substring(0, MAX_BASE_SLUG_LENGTH).replaceAll("-+$", "");
            if (slug.isEmpty()) {
                slug = "workspace";
            }
        }
        return slug;
    }

    private String normalizeDescription(String description) {
        if (description == null) {
            return null;
        }
        String trimmed = description.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private WorkspaceResponse toWorkspaceResponse(Workspace workspace, WorkspaceRole role) {
        return new WorkspaceResponse(
                workspace.getId(),
                workspace.getName(),
                workspace.getSlug(),
                workspace.getDescription(),
                role,
                workspace.getCreatedAt(),
                workspace.getUpdatedAt()
        );
    }

    private WorkspaceMemberResponse toMemberResponse(WorkspaceMember member) {
        User user = member.getUser();
        return new WorkspaceMemberResponse(
                user.getId(),
                user.getFullName(),
                user.getEmail(),
                member.getRole(),
                member.getQaRole(),
                authorizationService.effectiveQaRole(member),
                member.getJoinedAt()
        );
    }
}
