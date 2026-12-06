package com.devpulse.backend.sprint.service;

/**
 * Thrown on sprint concurrency or uniqueness conflicts (e.g., multiple active sprints or duplicate issue assignment).
 */
public class SprintConflictException extends RuntimeException {

    public SprintConflictException(String message) {
        super(message);
    }
}
