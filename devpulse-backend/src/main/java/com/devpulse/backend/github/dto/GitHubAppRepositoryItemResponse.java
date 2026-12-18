package com.devpulse.backend.github.dto;

/**
 * Safe repository metadata item returned during GitHub App repository discovery.
 */
public record GitHubAppRepositoryItemResponse(
        long githubRepositoryId,
        String ownerLogin,
        String repositoryName,
        String fullName,
        String htmlUrl,
        String defaultBranch,
        boolean privateRepo
) {
}
