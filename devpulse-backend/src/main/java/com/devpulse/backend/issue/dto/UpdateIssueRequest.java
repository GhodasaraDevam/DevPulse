package com.devpulse.backend.issue.dto;

import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueType;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Partial-update payload for an existing issue.
 */
public record UpdateIssueRequest(
        @Size(min = 2, max = 200, message = "Issue title must be between 2 and 200 characters")
        String title,

        @Size(max = 10000, message = "Description must not exceed 10000 characters")
        String description,

        IssueType issueType,

        IssuePriority priority,

        UUID assigneeId,

        LocalDate dueDate,

        List<UUID> labelIds
) {
}
