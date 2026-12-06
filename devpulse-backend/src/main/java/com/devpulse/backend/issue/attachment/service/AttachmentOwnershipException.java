package com.devpulse.backend.issue.attachment.service;

/**
 * Thrown when a user attempts to delete an attachment uploaded by another user.
 */
public class AttachmentOwnershipException extends RuntimeException {

    public AttachmentOwnershipException(String message) {
        super(message);
    }
}
