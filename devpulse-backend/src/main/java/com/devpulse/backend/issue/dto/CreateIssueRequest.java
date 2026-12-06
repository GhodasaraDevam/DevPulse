package com.devpulse.backend.issue.dto;

import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Request payload to create an issue within a project.
 */
public record CreateIssueRequest(
        @NotBlank(message = "Issue title is required")
        @Size(min = 2, max = 200, message = "Issue title must be between 2 and 200 characters")
        String title,

        @Size(max = 10000, message = "Description must not exceed 10000 characters")
        String description,

        @NotNull(message = "Issue type is required")
        IssueType issueType,

        @NotNull(message = "Issue priority is required")
        IssuePriority priority,

        UUID assigneeId,

        LocalDate dueDate,

        List<UUID> labelIds
) {
}
