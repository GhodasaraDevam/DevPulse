package com.devpulse.backend.defect.service;

/**
 * Thrown when a defect attachment is not found within the scoped defect.
 */
public class DefectAttachmentNotFoundException extends RuntimeException {
    public DefectAttachmentNotFoundException(String message) {
        super(message);
    }
}
