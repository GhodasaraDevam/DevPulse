package com.devpulse.backend.issue.service;

/**
 * Thrown when a label name already exists (case-insensitively) within the workspace.
 */
public class DuplicateIssueLabelException extends RuntimeException {

    public DuplicateIssueLabelException(String message) {
        super(message);
    }
}
