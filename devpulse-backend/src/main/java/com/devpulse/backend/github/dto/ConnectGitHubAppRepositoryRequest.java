package com.devpulse.backend.github.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Request payload to connect a repository verified via the workspace's GitHub App installation.
 */
public record ConnectGitHubAppRepositoryRequest(
        @NotNull(message = "GitHub repository ID is required")
        @Positive(message = "GitHub repository ID must be positive")
        Long githubRepositoryId
) {
}
