package com.devpulse.backend.notification.dto;

/**
 * Unread notification count response for the authenticated user.
 */
public record UnreadCountResponse(long unreadCount) {
}
