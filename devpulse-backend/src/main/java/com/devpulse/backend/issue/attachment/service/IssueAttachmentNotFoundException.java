package com.devpulse.backend.issue.attachment.service;

/**
 * Thrown when an issue attachment cannot be found or does not belong to the requested issue.
 */
public class IssueAttachmentNotFoundException extends RuntimeException {

    public IssueAttachmentNotFoundException(String message) {
        super(message);
    }
}
