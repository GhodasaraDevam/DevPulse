package com.devpulse.backend.github.dto;

import java.util.List;

/**
 * Collection response for GitHub references linked to a single DevPulse issue.
 */
public record GitHubIssueReferenceListResponse(
        List<GitHubIssueReferenceResponse> items
) {
}
