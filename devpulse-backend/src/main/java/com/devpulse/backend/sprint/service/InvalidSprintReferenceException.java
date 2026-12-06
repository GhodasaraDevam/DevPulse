package com.devpulse.backend.sprint.service;

/**
 * Thrown when a sprint request has invalid date ranges or mismatched resource references.
 */
public class InvalidSprintReferenceException extends RuntimeException {

    public InvalidSprintReferenceException(String message) {
        super(message);
    }
}
