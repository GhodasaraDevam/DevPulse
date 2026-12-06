package com.devpulse.backend.issue.comment.dto;

import java.util.List;

/**
 * Paginated issue comments response.
 */
public record IssueCommentPageResponse(
        List<IssueCommentResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
