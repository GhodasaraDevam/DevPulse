package com.devpulse.backend.issue.attachment.dto;

import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import java.time.Instant;
import java.util.UUID;

public record StorageCleanupTaskSummaryResponse(
        UUID id,
        UUID workspaceId,
        UUID projectId,
        String storageKey,
        StorageCleanupStatus status,
        int attempts,
        Instant nextAttemptAt,
        String lastError,
        Instant createdAt,
        Instant completedAt
) {
}
