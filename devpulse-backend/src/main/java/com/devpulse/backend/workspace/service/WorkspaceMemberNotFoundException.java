package com.devpulse.backend.workspace.service;

/**
 * Thrown when a target membership record does not exist in the workspace.
 */
public class WorkspaceMemberNotFoundException extends RuntimeException {

    public WorkspaceMemberNotFoundException(String message) {
        super(message);
    }
}
