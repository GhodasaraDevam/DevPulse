package com.devpulse.backend.issue.dto;

import java.util.List;

/**
 * Paginated issue list response with pagination metadata.
 */
public record IssuePageResponse(
        List<IssueResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
