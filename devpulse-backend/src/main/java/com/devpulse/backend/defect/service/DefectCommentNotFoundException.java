package com.devpulse.backend.defect.service;

/**
 * Thrown when a defect comment is not found within the scoped defect.
 */
public class DefectCommentNotFoundException extends RuntimeException {
    public DefectCommentNotFoundException(String message) {
        super(message);
    }
}
