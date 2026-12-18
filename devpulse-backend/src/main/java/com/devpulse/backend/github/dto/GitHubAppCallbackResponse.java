package com.devpulse.backend.github.dto;

import com.devpulse.backend.github.entity.GitHubInstallationStatus;
import java.util.UUID;

/**
 * Safe summary returned after processing a GitHub App setup callback.
 */
public record GitHubAppCallbackResponse(
        UUID installationRecordId,
        Long githubInstallationId,
        String accountLogin,
        String accountType,
        GitHubInstallationStatus status,
        String setupAction,
        UUID workspaceId,
        UUID projectId
) {
}
