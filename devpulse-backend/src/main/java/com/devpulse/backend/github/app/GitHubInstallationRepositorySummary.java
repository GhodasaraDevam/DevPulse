package com.devpulse.backend.github.app;

/**
 * Summary of a repository accessible to a GitHub App installation.
 */
public record GitHubInstallationRepositorySummary(
        long id,
        String ownerLogin,
        String name,
        String fullName,
        String htmlUrl,
        String defaultBranch,
        boolean privateRepo
) {
}
