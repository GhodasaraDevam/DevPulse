package com.devpulse.backend.issue.dto;

import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Safe representation of an issue and its assigned labels.
 */
public record IssueResponse(
        UUID id,
        UUID workspaceId,
        UUID projectId,
        String issueKey,
        String title,
        String description,
        IssueType issueType,
        IssueStatus status,
        IssuePriority priority,
        UUID reporterId,
        UUID assigneeId,
        LocalDate dueDate,
        List<IssueLabelResponse> labels,
        Instant createdAt,
        Instant updatedAt
) {
}
