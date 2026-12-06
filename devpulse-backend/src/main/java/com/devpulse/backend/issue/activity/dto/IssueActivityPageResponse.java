package com.devpulse.backend.issue.activity.dto;

import java.util.List;

/**
 * Paginated issue activity history response.
 */
public record IssueActivityPageResponse(
        List<IssueActivityResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
