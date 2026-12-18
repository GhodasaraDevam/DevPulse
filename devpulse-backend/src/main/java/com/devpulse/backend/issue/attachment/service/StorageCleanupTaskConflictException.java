package com.devpulse.backend.issue.attachment.service;

public class StorageCleanupTaskConflictException extends RuntimeException {
    public StorageCleanupTaskConflictException(String message) {
        super(message);
    }
}
