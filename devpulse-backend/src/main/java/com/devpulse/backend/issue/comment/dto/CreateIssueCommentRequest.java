package com.devpulse.backend.issue.comment.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request payload to create an issue comment.
 */
public record CreateIssueCommentRequest(
        @NotBlank(message = "Comment content is required")
        @Size(max = 10000, message = "Comment content must not exceed 10000 characters")
        String content
) {
}
