package com.devpulse.backend.issue.service;

/**
 * Thrown when a label does not exist or does not belong to the requested workspace.
 */
public class IssueLabelNotFoundException extends RuntimeException {

    public IssueLabelNotFoundException(String message) {
        super(message);
    }
}
