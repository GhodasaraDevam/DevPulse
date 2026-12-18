package com.devpulse.backend.github.app;

import java.time.Instant;

/**
 * Short-lived GitHub App installation access token.
 * Redacts the token value in {@link #toString()} to prevent accidental logging.
 */
public record GitHubInstallationToken(
        String token,
        Instant expiresAt
) {
    @Override
    public String toString() {
        return "GitHubInstallationToken[token=[REDACTED], expiresAt=" + expiresAt + "]";
    }
}
