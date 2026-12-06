package com.devpulse.backend.sprint.dto;

import java.util.List;

/**
 * Paginated sprint list response with pagination metadata.
 */
public record SprintPageResponse(
        List<SprintResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
