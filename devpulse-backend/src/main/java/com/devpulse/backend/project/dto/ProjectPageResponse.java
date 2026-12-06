package com.devpulse.backend.project.dto;

import java.util.List;

/**
 * Paginated project list response with pagination metadata.
 */
public record ProjectPageResponse(
        List<ProjectResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
