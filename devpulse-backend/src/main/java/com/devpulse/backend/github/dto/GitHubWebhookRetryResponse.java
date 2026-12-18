package com.devpulse.backend.github.dto;

import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Response returned when an eligible failed GitHub webhook delivery is queued for controlled retry.
 */
public record GitHubWebhookRetryResponse(
        UUID deliveryId,
        String githubDeliveryId,
        WebhookDeliveryStatus status,
        int previousAttempts,
        UUID retryAuditId,
        Instant requestedAt
) {
}
