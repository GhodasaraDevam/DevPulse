package com.devpulse.backend.issue.service;

/**
 * Thrown when an issue references an invalid assignee or label outside the workspace.
 */
public class InvalidIssueReferenceException extends RuntimeException {

    public InvalidIssueReferenceException(String message) {
        super(message);
    }
}
