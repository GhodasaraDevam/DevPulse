package com.devpulse.backend.sprint.controller;

import com.devpulse.backend.issue.dto.IssuePageResponse;
import com.devpulse.backend.sprint.dto.CreateSprintRequest;
import com.devpulse.backend.sprint.dto.SprintPageResponse;
import com.devpulse.backend.sprint.dto.SprintResponse;
import com.devpulse.backend.sprint.dto.UpdateSprintRequest;
import com.devpulse.backend.sprint.entity.SprintStatus;
import com.devpulse.backend.sprint.service.SprintService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for project-scoped sprint lifecycle and sprint-issue assignments.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/sprints")
public class SprintController {

    private final SprintService sprintService;

    public SprintController(SprintService sprintService) {
        this.sprintService = sprintService;
    }

    @PostMapping
    public ResponseEntity<SprintResponse> createSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody CreateSprintRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(sprintService.createSprint(workspaceId, projectId, userId, request));
    }

    @GetMapping
    public ResponseEntity<SprintPageResponse> listSprints(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(required = false) SprintStatus status,
            @PageableDefault(size = 20, sort = "startDate", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(sprintService.listSprints(workspaceId, projectId, userId, status, pageable));
    }

    @GetMapping("/{sprintId}")
    public ResponseEntity<SprintResponse> getSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(sprintService.getSprint(workspaceId, projectId, sprintId, userId));
    }

    @GetMapping("/{sprintId}/issues")
    public ResponseEntity<IssuePageResponse> listSprintIssues(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId,
            @PageableDefault(size = 20, sort = "addedAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(sprintService.listSprintIssues(workspaceId, projectId, sprintId, userId, pageable));
    }

    @PatchMapping("/{sprintId}")
    public ResponseEntity<SprintResponse> updateSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId,
            @Valid @RequestBody UpdateSprintRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(sprintService.updateSprint(workspaceId, projectId, sprintId, userId, request));
    }

    @PatchMapping("/{sprintId}/start")
    public ResponseEntity<SprintResponse> startSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(sprintService.startSprint(workspaceId, projectId, sprintId, userId));
    }

    @PatchMapping("/{sprintId}/complete")
    public ResponseEntity<SprintResponse> completeSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(sprintService.completeSprint(workspaceId, projectId, sprintId, userId));
    }

    @DeleteMapping("/{sprintId}")
    public ResponseEntity<Void> deleteSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        sprintService.deleteSprint(workspaceId, projectId, sprintId, userId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{sprintId}/issues/{issueId}")
    public ResponseEntity<Void> addIssueToSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId,
            @PathVariable UUID issueId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        sprintService.addIssueToSprint(workspaceId, projectId, sprintId, issueId, userId);
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @DeleteMapping("/{sprintId}/issues/{issueId}")
    public ResponseEntity<Void> removeIssueFromSprint(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID sprintId,
            @PathVariable UUID issueId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        sprintService.removeIssueFromSprint(workspaceId, projectId, sprintId, issueId, userId);
        return ResponseEntity.noContent().build();
    }
}
