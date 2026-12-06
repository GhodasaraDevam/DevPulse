package com.devpulse.backend.kanban.dto;

import com.devpulse.backend.issue.dto.IssueResponse;
import com.devpulse.backend.issue.entity.IssueStatus;
import java.util.List;

/**
 * Represents a single status column on the Kanban board with independent pagination metadata.
 */
public record KanbanColumnResponse(
        IssueStatus status,
        String displayName,
        long totalIssues,
        List<IssueResponse> issues,
        int page,
        int size,
        int totalPages,
        boolean first,
        boolean last
) {
}
