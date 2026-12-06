package com.devpulse.backend.workspace.service;

/**
 * Thrown when attempting to add a user who is already a member of the workspace.
 */
public class DuplicateWorkspaceMemberException extends RuntimeException {

    public DuplicateWorkspaceMemberException(String message) {
        super(message);
    }
}
