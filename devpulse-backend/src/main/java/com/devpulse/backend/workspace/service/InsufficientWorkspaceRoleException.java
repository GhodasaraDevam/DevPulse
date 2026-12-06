package com.devpulse.backend.workspace.service;

/**
 * Thrown when a workspace member lacks the required role for an operation.
 */
public class InsufficientWorkspaceRoleException extends RuntimeException {

    public InsufficientWorkspaceRoleException(String message) {
        super(message);
    }
}
