package com.devpulse.backend.issue.comment.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe representation of an issue comment with author display details.
 */
public record IssueCommentResponse(
        UUID id,
        UUID issueId,
        UUID authorId,
        String authorName,
        String authorEmail,
        String content,
        Instant createdAt,
        Instant updatedAt
) {
}
