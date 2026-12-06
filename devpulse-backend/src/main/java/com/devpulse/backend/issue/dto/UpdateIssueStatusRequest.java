package com.devpulse.backend.issue.dto;

import com.devpulse.backend.issue.entity.IssueStatus;
import jakarta.validation.constraints.NotNull;

/**
 * Request payload to transition an issue's workflow status.
 */
public record UpdateIssueStatusRequest(
        @NotNull(message = "Issue status is required")
        IssueStatus status
) {
}
