package com.devpulse.backend.github.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe public representation of a connected GitHub repository.
 */
public record GitHubRepositoryResponse(
        UUID id,
        UUID workspaceId,
        UUID projectId,
        long githubRepositoryId,
        String ownerLogin,
        String repositoryName,
        String fullName,
        String htmlUrl,
        String defaultBranch,
        Long installationId,
        boolean active,
        Instant createdAt,
        Instant updatedAt
) {
}
