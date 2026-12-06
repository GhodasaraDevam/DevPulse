package com.devpulse.backend.issue.service;

/**
 * Thrown when an issue status transition violates the allowed workflow transition rules.
 */
public class InvalidIssueTransitionException extends RuntimeException {

    public InvalidIssueTransitionException(String message) {
        super(message);
    }
}
