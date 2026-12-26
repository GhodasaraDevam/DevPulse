package com.devpulse.backend.defect.service;

/**
 * Thrown when an optimistic-lock version mismatch occurs on a defect mutation.
 */
public class DefectVersionConflictException extends RuntimeException {
    private final Long currentVersion;

    public DefectVersionConflictException(String message, Long currentVersion) {
        super(message);
        this.currentVersion = currentVersion;
    }

    public Long getCurrentVersion() {
        return currentVersion;
    }
}
