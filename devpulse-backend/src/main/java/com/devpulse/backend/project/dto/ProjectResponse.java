package com.devpulse.backend.project.dto;

import com.devpulse.backend.project.entity.ProjectStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe project representation returned by project APIs.
 */
public record ProjectResponse(
        UUID id,
        UUID workspaceId,
        String name,
        String projectKey,
        String description,
        ProjectStatus status,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt
) {
}
