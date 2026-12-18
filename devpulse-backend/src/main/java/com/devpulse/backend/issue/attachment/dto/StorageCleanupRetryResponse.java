package com.devpulse.backend.issue.attachment.dto;

import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import java.time.Instant;
import java.util.UUID;

public record StorageCleanupRetryResponse(
        UUID id,
        UUID workspaceId,
        UUID projectId,
        StorageCleanupStatus status,
        int attempts,
        Instant nextAttemptAt
) {
}
