package com.devpulse.backend.github.controller;

import com.devpulse.backend.github.dto.ConnectGitHubRepositoryRequest;
import com.devpulse.backend.github.dto.GitHubRepositoryResponse;
import com.devpulse.backend.github.service.GitHubRepositoryService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for connecting, viewing, and disconnecting a GitHub repository on a project.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/github")
public class GitHubRepositoryController {

    private final GitHubRepositoryService repositoryService;

    public GitHubRepositoryController(GitHubRepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    @PostMapping
    public ResponseEntity<GitHubRepositoryResponse> connectRepository(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody ConnectGitHubRepositoryRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(repositoryService.connectRepository(workspaceId, projectId, userId, request));
    }

    @GetMapping
    public ResponseEntity<GitHubRepositoryResponse> getRepository(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(repositoryService.getRepository(workspaceId, projectId, userId));
    }

    @DeleteMapping
    public ResponseEntity<Void> disconnectRepository(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        repositoryService.disconnectRepository(workspaceId, projectId, userId);
        return ResponseEntity.noContent().build();
    }
}
