package com.devpulse.backend.issue.attachment.dto;

import com.devpulse.backend.auth.dto.UserSummaryResponse;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe public representation of an issue attachment without internal storage keys or credentials.
 */
public record IssueAttachmentResponse(
        UUID id,
        UUID issueId,
        String originalFilename,
        String contentType,
        long fileSize,
        String checksumSha256,
        UserSummaryResponse uploadedBy,
        Instant createdAt
) {
}
