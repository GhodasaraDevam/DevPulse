package com.devpulse.backend.issue.attachment.service;

public class StorageCleanupTaskNotFoundException extends RuntimeException {
    public StorageCleanupTaskNotFoundException(String message) {
        super(message);
    }
}
