package com.devpulse.backend.issue.attachment.entity;

/**
 * Lifecycle state for issue attachment metadata to support recoverable two-phase deletion.
 */
public enum AttachmentStatus {
    ACTIVE,
    PENDING_DELETION
}
