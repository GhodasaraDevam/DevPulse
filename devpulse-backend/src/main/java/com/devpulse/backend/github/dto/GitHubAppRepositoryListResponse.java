package com.devpulse.backend.github.dto;

import java.util.List;

/**
 * Paginated list of repositories accessible to the workspace's GitHub App installation.
 */
public record GitHubAppRepositoryListResponse(
        int totalCount,
        int page,
        int perPage,
        boolean hasNext,
        List<GitHubAppRepositoryItemResponse> items
) {
}
