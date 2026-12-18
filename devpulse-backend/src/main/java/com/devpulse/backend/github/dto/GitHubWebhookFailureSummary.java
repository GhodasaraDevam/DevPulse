package com.devpulse.backend.github.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Operational summary of a failed GitHub webhook delivery without exposing raw payloads or tokens.
 */
public record GitHubWebhookFailureSummary(
        UUID id,
        String githubDeliveryId,
        String eventType,
        int attempts,
        Instant lastFailedAt,
        String lastError,
        Instant receivedAt
) {
}
