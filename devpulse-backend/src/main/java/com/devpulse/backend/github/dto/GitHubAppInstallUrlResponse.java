package com.devpulse.backend.github.dto;

import java.time.Instant;

/**
 * Response containing the GitHub App installation setup URL and state expiration timestamp.
 */
public record GitHubAppInstallUrlResponse(
        String installUrl,
        Instant expiresAt
) {
}
