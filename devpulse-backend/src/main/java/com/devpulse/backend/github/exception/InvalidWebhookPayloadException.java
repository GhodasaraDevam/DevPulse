package com.devpulse.backend.github.exception;

/**
 * Thrown when a GitHub webhook request is missing required headers, exceeds size limits, or has invalid JSON.
 */
public class InvalidWebhookPayloadException extends RuntimeException {

    public InvalidWebhookPayloadException(String message) {
        super(message);
    }
}
