package com.devpulse.backend.notification.dto;

import com.devpulse.backend.notification.entity.NotificationType;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe public representation of a persistent user notification.
 */
public record NotificationResponse(
        UUID id,
        UUID workspaceId,
        NotificationType notificationType,
        String title,
        String message,
        String resourceType,
        UUID resourceId,
        boolean isRead,
        Instant readAt,
        Instant createdAt
) {
}
