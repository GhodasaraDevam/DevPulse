package com.devpulse.backend.issue.service;

/**
 * Thrown when an issue does not exist or does not belong to the requested project/workspace.
 */
public class IssueNotFoundException extends RuntimeException {

    public IssueNotFoundException(String message) {
        super(message);
    }
}
