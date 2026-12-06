package com.devpulse.backend.sprint.service;

/**
 * Thrown when a sprint lifecycle transition or operation is invalid for its current status.
 */
public class InvalidSprintTransitionException extends RuntimeException {

    public InvalidSprintTransitionException(String message) {
        super(message);
    }
}
