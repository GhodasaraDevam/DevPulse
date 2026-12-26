package com.devpulse.backend.workspace.service;

import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Centralized server-side RBAC enforcement for workspace membership, workspace roles, and QA defect roles.
 */
@Service
public class WorkspaceAuthorizationService {

    private final WorkspaceMemberRepository workspaceMemberRepository;

    public WorkspaceAuthorizationService(WorkspaceMemberRepository workspaceMemberRepository) {
        this.workspaceMemberRepository = workspaceMemberRepository;
    }

    /**
     * Verifies that the user is a member of the workspace.
     * Returns 404 for both missing workspaces and non-members to avoid leaking workspace existence.
     */
    @Transactional(readOnly = true)
    public WorkspaceMember requireMembership(UUID workspaceId, UUID userId) {
        return workspaceMemberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId)
                .orElseThrow(() -> new WorkspaceNotFoundException("Workspace not found"));
    }

    @Transactional(readOnly = true)
    public WorkspaceMember requireRole(UUID workspaceId, UUID userId, WorkspaceRole... allowedRoles) {
        WorkspaceMember membership = requireMembership(workspaceId, userId);
        boolean permitted = Arrays.stream(allowedRoles)
                .anyMatch(role -> role == membership.getRole());
        if (!permitted) {
            throw new InsufficientWorkspaceRoleException("Insufficient workspace permissions");
        }
        return membership;
    }

    @Transactional(readOnly = true)
    public WorkspaceMember requireAdmin(UUID workspaceId, UUID userId) {
        return requireRole(workspaceId, userId, WorkspaceRole.ADMIN);
    }

    /**
     * Returns {@code true} strictly when the member holds workspace role {@link WorkspaceRole#ADMIN}.
     * Normal {@code MEMBER} and {@code MAINTAINER} users can never obtain QA admin rights via {@code qa_role}.
     */
    public boolean isQaAdmin(WorkspaceMember membership) {
        return membership != null && membership.getRole() == WorkspaceRole.ADMIN;
    }

    /**
     * Returns the effective QA role label for authorization decisions and immutable audit snapshots.
     * Workspace {@code ADMIN} resolves to {@code "ADMIN"} implicitly; all other members resolve strictly
     * to their explicitly assigned {@link QaRole}.
     */
    public String effectiveQaRole(WorkspaceMember membership) {
        if (isQaAdmin(membership)) {
            return WorkspaceRole.ADMIN.name();
        }
        QaRole qaRole = membership != null ? membership.getQaRole() : null;
        return qaRole != null ? qaRole.name() : QaRole.NONE.name();
    }

    @Transactional(readOnly = true)
    public WorkspaceMember requireQaAdmin(UUID workspaceId, UUID userId) {
        return requireAdmin(workspaceId, userId);
    }

    /**
     * Requires either implicit QA admin rights (workspace {@link WorkspaceRole#ADMIN})
     * or one of the explicitly allowed {@link QaRole} values.
     */
    @Transactional(readOnly = true)
    public WorkspaceMember requireQaRole(UUID workspaceId, UUID userId, QaRole... allowedQaRoles) {
        WorkspaceMember membership = requireMembership(workspaceId, userId);
        if (isQaAdmin(membership)) {
            return membership;
        }
        QaRole assigned = membership.getQaRole();
        boolean permitted = assigned != null && Arrays.stream(allowedQaRoles)
                .anyMatch(role -> role == assigned);
        if (!permitted) {
            throw new InsufficientWorkspaceRoleException("Insufficient QA permissions");
        }
        return membership;
    }

    /**
     * Enforces QA verification authorization and strict separation of duties.
     * The resolver can never verify their own fix, even if they hold workspace {@link WorkspaceRole#ADMIN}.
     */
    @Transactional(readOnly = true)
    public WorkspaceMember requireCanVerifyDefect(UUID workspaceId, UUID actorUserId, UUID lastResolvedByUserId) {
        WorkspaceMember membership = requireQaRole(workspaceId, actorUserId, QaRole.QA, QaRole.QA_LEAD);
        if (lastResolvedByUserId != null && lastResolvedByUserId.equals(actorUserId)) {
            throw new InsufficientWorkspaceRoleException(
                    "Separation of duties violation: the developer who resolved this defect cannot verify it"
            );
        }
        return membership;
    }

    /**
     * Enforces QA confirmation authorization for {@code PENDING_QA_REVIEW} dispositions and strict
     * separation of duties. The proposer can never confirm their own disposition, even if they hold
     * workspace {@link WorkspaceRole#ADMIN}.
     */
    @Transactional(readOnly = true)
    public WorkspaceMember requireCanConfirmPendingReview(
            UUID workspaceId,
            UUID actorUserId,
            UUID proposedByUserId
    ) {
        WorkspaceMember membership = requireQaRole(workspaceId, actorUserId, QaRole.QA, QaRole.QA_LEAD);
        if (proposedByUserId != null && proposedByUserId.equals(actorUserId)) {
            throw new InsufficientWorkspaceRoleException(
                    "Separation of duties violation: the user who proposed this disposition cannot confirm it"
            );
        }
        return membership;
    }
}
