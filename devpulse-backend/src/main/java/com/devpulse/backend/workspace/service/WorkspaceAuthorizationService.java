package com.devpulse.backend.workspace.service;

import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Centralized server-side RBAC enforcement for workspace membership and roles.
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
}
