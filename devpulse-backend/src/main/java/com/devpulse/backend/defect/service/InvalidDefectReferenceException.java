package com.devpulse.backend.defect.service;

/**
 * Thrown when a defect references an invalid assignee, QA owner, label, issue, or duplicate target.
 */
public class InvalidDefectReferenceException extends RuntimeException {
    public InvalidDefectReferenceException(String message) {
        super(message);
    }
}
