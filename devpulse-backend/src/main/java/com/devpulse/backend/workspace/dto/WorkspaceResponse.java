package com.devpulse.backend.workspace.dto;

import com.devpulse.backend.workspace.entity.WorkspaceRole;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe workspace representation including the authenticated user's role.
 */
public record WorkspaceResponse(
        UUID id,
        String name,
        String slug,
        String description,
        WorkspaceRole role,
        Instant createdAt,
        Instant updatedAt
) {
}
