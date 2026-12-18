package com.devpulse.backend.github.app;

import java.util.List;

/**
 * Paginated response from GitHub's {@code GET /installation/repositories} endpoint.
 */
public record GitHubInstallationRepositoryPage(
        int totalCount,
        int page,
        int perPage,
        boolean hasNext,
        List<GitHubInstallationRepositorySummary> repositories
) {
}
