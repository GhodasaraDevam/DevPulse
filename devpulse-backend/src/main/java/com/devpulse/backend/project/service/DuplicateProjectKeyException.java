package com.devpulse.backend.project.service;

/**
 * Thrown when a project key already exists within the target workspace.
 */
public class DuplicateProjectKeyException extends RuntimeException {

    public DuplicateProjectKeyException(String message) {
        super(message);
    }
}
