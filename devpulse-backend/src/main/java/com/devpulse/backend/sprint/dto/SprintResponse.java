package com.devpulse.backend.sprint.dto;

import com.devpulse.backend.sprint.entity.SprintStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Safe representation of a sprint including its assigned issue count.
 */
public record SprintResponse(
        UUID id,
        UUID workspaceId,
        UUID projectId,
        String name,
        String goal,
        LocalDate startDate,
        LocalDate endDate,
        SprintStatus status,
        long issueCount,
        Instant createdAt,
        Instant updatedAt
) {
}
