package com.devpulse.backend.github.exception;

/**
 * Thrown when a GitHub webhook delivery is not in an eligible state for manual retry.
 */
public class GitHubWebhookDeliveryConflictException extends RuntimeException {

    public GitHubWebhookDeliveryConflictException(String message) {
        super(message);
    }
}
