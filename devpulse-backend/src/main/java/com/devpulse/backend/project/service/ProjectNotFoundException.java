package com.devpulse.backend.project.service;

/**
 * Thrown when a project does not exist or does not belong to the requested workspace.
 */
public class ProjectNotFoundException extends RuntimeException {

    public ProjectNotFoundException(String message) {
        super(message);
    }
}
