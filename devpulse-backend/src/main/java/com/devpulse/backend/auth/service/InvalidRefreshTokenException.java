package com.devpulse.backend.auth.service;

/**
 * Thrown when a refresh token is missing, unknown, expired, or revoked.
 */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException(String message) {
        super(message);
    }
}
