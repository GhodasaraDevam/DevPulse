package com.devpulse.backend.sprint.service;

/**
 * Thrown when a sprint does not exist or does not belong to the requested project.
 */
public class SprintNotFoundException extends RuntimeException {

    public SprintNotFoundException(String message) {
        super(message);
    }
}
