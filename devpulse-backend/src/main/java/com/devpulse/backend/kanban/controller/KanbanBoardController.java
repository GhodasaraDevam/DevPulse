package com.devpulse.backend.kanban.controller;

import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.kanban.dto.KanbanBoardResponse;
import com.devpulse.backend.kanban.service.KanbanBoardService;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for the project Kanban board read model.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/board")
public class KanbanBoardController {

    private final KanbanBoardService kanbanBoardService;

    public KanbanBoardController(KanbanBoardService kanbanBoardService) {
        this.kanbanBoardService = kanbanBoardService;
    }

    @GetMapping
    public ResponseEntity<KanbanBoardResponse> getBoard(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) UUID reporterId,
            @RequestParam(required = false) IssuePriority priority,
            @RequestParam(required = false) IssueType issueType,
            @RequestParam(required = false) UUID labelId,
            @RequestParam(required = false) UUID sprintId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(kanbanBoardService.getBoard(
                workspaceId,
                projectId,
                userId,
                assigneeId,
                reporterId,
                priority,
                issueType,
                labelId,
                sprintId,
                search,
                page,
                size
        ));
    }
}
