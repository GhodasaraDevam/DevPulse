package com.devpulse.backend.github.exception;

/**
 * Thrown when a GitHub webhook request is missing a valid HMAC-SHA256 signature.
 */
public class InvalidWebhookSignatureException extends RuntimeException {

    public InvalidWebhookSignatureException(String message) {
        super(message);
    }
}
