package com.devpulse.backend.notification.dto;

import java.util.List;

/**
 * Paginated notifications response.
 */
public record NotificationPageResponse(
        List<NotificationResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
