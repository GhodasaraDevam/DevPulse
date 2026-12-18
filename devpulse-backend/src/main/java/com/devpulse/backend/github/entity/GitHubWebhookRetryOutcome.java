package com.devpulse.backend.github.entity;

/**
 * Outcome of a manual administrator/maintainer retry request on a failed GitHub webhook delivery.
 */
public enum GitHubWebhookRetryOutcome {
    QUEUED,
    PROCESSED,
    FAILED
}
