package com.devpulse.backend.workspace.dto;

import com.devpulse.backend.workspace.entity.QaRole;
import jakarta.validation.constraints.NotNull;

/**
 * Request payload to assign an explicit QA defect-management role to a workspace member.
 * Only {@code NONE}, {@code QA}, {@code QA_LEAD}, {@code DEVELOPER}, and {@code PROJECT_MANAGER} are permitted.
 */
public record UpdateWorkspaceMemberQaRoleRequest(
        @NotNull(message = "QA role is required")
        QaRole qaRole
) {
}
