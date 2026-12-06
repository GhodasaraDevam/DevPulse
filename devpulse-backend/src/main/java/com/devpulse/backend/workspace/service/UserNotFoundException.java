package com.devpulse.backend.workspace.service;

/**
 * Thrown when a target user account does not exist or is inactive.
 */
public class UserNotFoundException extends RuntimeException {

    public UserNotFoundException(String message) {
        super(message);
    }
}
