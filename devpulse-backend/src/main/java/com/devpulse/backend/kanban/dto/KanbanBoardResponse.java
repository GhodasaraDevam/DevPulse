package com.devpulse.backend.kanban.dto;

import java.util.List;
import java.util.UUID;

/**
 * Read-model response representing the workspace/project Kanban board across all six workflow columns.
 */
public record KanbanBoardResponse(
        UUID workspaceId,
        UUID projectId,
        long totalIssues,
        List<KanbanColumnResponse> columns
) {
}
