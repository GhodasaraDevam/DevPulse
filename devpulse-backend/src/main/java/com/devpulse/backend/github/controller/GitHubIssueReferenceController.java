package com.devpulse.backend.github.controller;

import com.devpulse.backend.github.dto.GitHubIssueReferenceListResponse;
import com.devpulse.backend.github.service.GitHubIssueReferenceService;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only REST controller for GitHub commit and pull-request references linked to a DevPulse issue.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/issues/{issueId}/github-references")
public class GitHubIssueReferenceController {

    private final GitHubIssueReferenceService referenceService;

    public GitHubIssueReferenceController(GitHubIssueReferenceService referenceService) {
        this.referenceService = referenceService;
    }

    @GetMapping
    public ResponseEntity<GitHubIssueReferenceListResponse> listReferences(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(referenceService.listReferences(workspaceId, projectId, issueId, userId));
    }
}
