package com.devpulse.backend.github.dto;

/**
 * Response returned by the GitHub webhook ingestion endpoint.
 */
public record GitHubWebhookResponse(
        String deliveryId,
        String eventType,
        String status
) {
}
