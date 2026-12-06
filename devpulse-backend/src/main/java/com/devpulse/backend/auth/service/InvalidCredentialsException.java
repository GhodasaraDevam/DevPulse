package com.devpulse.backend.auth.service;

/**
 * Thrown when login or user authentication fails.
 */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException(String message) {
        super(message);
    }
}
