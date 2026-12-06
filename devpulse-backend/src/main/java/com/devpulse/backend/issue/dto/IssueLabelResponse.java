package com.devpulse.backend.issue.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe representation of a workspace-scoped issue label.
 */
public record IssueLabelResponse(
        UUID id,
        UUID workspaceId,
        String name,
        String color,
        Instant createdAt
) {
}
