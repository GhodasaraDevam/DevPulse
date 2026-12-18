package com.devpulse.backend.github.exception;

/**
 * Thrown when a GitHub webhook delivery record is not found for the requested project repository.
 */
public class GitHubWebhookDeliveryNotFoundException extends RuntimeException {

    public GitHubWebhookDeliveryNotFoundException(String message) {
        super(message);
    }
}
