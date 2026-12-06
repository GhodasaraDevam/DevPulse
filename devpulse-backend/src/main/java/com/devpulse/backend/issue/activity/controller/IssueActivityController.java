package com.devpulse.backend.issue.activity.controller;

import com.devpulse.backend.issue.activity.dto.IssueActivityPageResponse;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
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
 * Read-only REST controller for append-only issue activity history.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/issues/{issueId}/activities")
public class IssueActivityController {

    private final IssueActivityService activityService;

    public IssueActivityController(IssueActivityService activityService) {
        this.activityService = activityService;
    }

    @GetMapping
    public ResponseEntity<IssueActivityPageResponse> listActivities(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @RequestParam(required = false) IssueActivityType activityType,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(activityService.listActivities(
                workspaceId, projectId, issueId, userId, activityType, actorId, page, size
        ));
    }
}
