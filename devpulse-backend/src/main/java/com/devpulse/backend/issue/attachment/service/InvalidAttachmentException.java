package com.devpulse.backend.issue.attachment.service;

/**
 * Thrown when an uploaded attachment fails validation (size, filename, content type, or signature).
 */
public class InvalidAttachmentException extends RuntimeException {

    public InvalidAttachmentException(String message) {
        super(message);
    }
}
