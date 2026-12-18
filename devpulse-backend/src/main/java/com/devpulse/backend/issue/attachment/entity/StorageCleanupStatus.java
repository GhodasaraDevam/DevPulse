package com.devpulse.backend.issue.attachment.entity;

/**
 * Processing lifecycle status for durable object-storage cleanup tasks.
 */
public enum StorageCleanupStatus {
    PENDING,
    PROCESSING,
    COMPLETED,
    FAILED
}
