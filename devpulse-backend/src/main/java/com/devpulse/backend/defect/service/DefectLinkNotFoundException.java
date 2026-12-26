package com.devpulse.backend.defect.service;

/**
 * Thrown when a defect link is not found within the scoped defect.
 */
public class DefectLinkNotFoundException extends RuntimeException {
    public DefectLinkNotFoundException(String message) {
        super(message);
    }
}
