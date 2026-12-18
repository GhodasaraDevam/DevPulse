package com.devpulse.backend.github.dto;

import com.devpulse.backend.github.entity.GitHubReferenceType;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe, read-only representation of a GitHub commit or pull-request linked to a DevPulse issue.
 */
public record GitHubIssueReferenceResponse(
        UUID id,
        GitHubReferenceType referenceType,
        String externalId,
        String title,
        String url,
        String authorLogin,
        String state,
        String headSha,
        Instant createdAt,
        Instant updatedAt
) {
}
