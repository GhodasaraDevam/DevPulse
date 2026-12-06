package com.devpulse.backend.notification.service;

/**
 * Thrown when a notification does not exist or does not belong to the authenticated user.
 */
public class NotificationNotFoundException extends RuntimeException {

    public NotificationNotFoundException(String message) {
        super(message);
    }
}
