package com.devpulse.backend.defect.service;

/**
 * Thrown when a defect conflicts with concurrent modifications, duplicate-chain rules,
 * or immutable defect-history deletion restrictions.
 */
public class DefectConflictException extends RuntimeException {
    public DefectConflictException(String message) {
        super(message);
    }
}
