package com.devpulse.backend.auth.service;

/**
 * Thrown when registration attempts to use an email address that is already registered.
 */
public class DuplicateEmailException extends RuntimeException {

    public DuplicateEmailException(String message) {
        super(message);
    }
}
