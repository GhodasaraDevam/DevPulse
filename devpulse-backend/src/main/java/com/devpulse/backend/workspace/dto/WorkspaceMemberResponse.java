package com.devpulse.backend.workspace.dto;

import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe workspace member representation without sensitive user credentials.
 */
public record WorkspaceMemberResponse(
        UUID userId,
        String fullName,
        String email,
        WorkspaceRole role,
        QaRole qaRole,
        String effectiveQaRole,
        Instant joinedAt
) {
}
