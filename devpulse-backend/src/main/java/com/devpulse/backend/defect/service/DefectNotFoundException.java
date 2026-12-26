package com.devpulse.backend.defect.service;

/**
 * Thrown when a requested defect is not found or not accessible within the workspace/project scope.
 */
public class DefectNotFoundException extends RuntimeException {
    public DefectNotFoundException(String message) {
        super(message);
    }
}
