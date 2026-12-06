package com.devpulse.backend.issue.activity.dto;

import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Safe representation of an append-only issue activity entry.
 */
public record IssueActivityResponse(
        UUID id,
        UUID issueId,
        UUID actorId,
        String actorName,
        IssueActivityType activityType,
        String description,
        Map<String, Object> metadata,
        Instant createdAt
) {
}
