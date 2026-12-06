package com.devpulse.backend.issue.attachment.service;

/**
 * Thrown when an object storage operation fails. Messages must never leak credentials or internal endpoints.
 */
public class AttachmentStorageException extends RuntimeException {

    public AttachmentStorageException(String message) {
        super(message);
    }

    public AttachmentStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
