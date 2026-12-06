package com.devpulse.backend.workspace.service;

/**
 * Thrown when an operation would remove or demote the last remaining ADMIN of a workspace.
 */
public class FinalAdminException extends RuntimeException {

    public FinalAdminException(String message) {
        super(message);
    }
}
