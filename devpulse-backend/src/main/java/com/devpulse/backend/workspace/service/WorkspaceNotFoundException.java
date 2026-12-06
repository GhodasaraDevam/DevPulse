package com.devpulse.backend.workspace.service;

/**
 * Thrown when a workspace does not exist or the authenticated user is not a member.
 */
public class WorkspaceNotFoundException extends RuntimeException {

    public WorkspaceNotFoundException(String message) {
        super(message);
    }
}
