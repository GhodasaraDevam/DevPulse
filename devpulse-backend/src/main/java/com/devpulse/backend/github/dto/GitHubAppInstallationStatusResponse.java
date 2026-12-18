package com.devpulse.backend.github.dto;

import com.devpulse.backend.github.entity.GitHubInstallationStatus;

/**
 * Project/workspace GitHub App availability and installation status for UI rendering.
 */
public record GitHubAppInstallationStatusResponse(
        boolean appEnabled,
        boolean manualConnectionEnabled,
        boolean installationConnected,
        Long githubInstallationId,
        String accountLogin,
        String accountType,
        GitHubInstallationStatus status
) {
}
