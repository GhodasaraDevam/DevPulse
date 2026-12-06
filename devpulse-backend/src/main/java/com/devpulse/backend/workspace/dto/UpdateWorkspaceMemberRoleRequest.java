package com.devpulse.backend.workspace.dto;

import com.devpulse.backend.workspace.entity.WorkspaceRole;
import jakarta.validation.constraints.NotNull;

/**
 * Request payload to change a workspace member's role.
 */
public record UpdateWorkspaceMemberRoleRequest(
        @NotNull(message = "Role is required")
        WorkspaceRole role
) {
}
