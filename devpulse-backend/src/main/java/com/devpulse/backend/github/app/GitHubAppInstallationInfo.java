package com.devpulse.backend.github.app;

import java.util.Map;

/**
 * Metadata retrieved from GitHub's {@code GET /app/installations/{installation_id}} endpoint.
 */
public record GitHubAppInstallationInfo(
        long id,
        String accountLogin,
        String accountType,
        boolean suspended,
        Map<String, String> permissions
) {
}
