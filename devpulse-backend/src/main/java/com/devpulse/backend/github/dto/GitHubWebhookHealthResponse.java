package com.devpulse.backend.github.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Project-scoped webhook delivery health summary for workspace administrators and maintainers.
 */
public record GitHubWebhookHealthResponse(
        boolean connected,
        long totalDeliveries,
        Map<String, Long> countsByStatus,
        Instant lastReceivedAt,
        Instant lastProcessedAt,
        List<GitHubWebhookFailureSummary> recentFailures
) {
}
