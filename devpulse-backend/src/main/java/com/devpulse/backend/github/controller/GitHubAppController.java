package com.devpulse.backend.github.controller;

import com.devpulse.backend.github.dto.ConnectGitHubAppRepositoryRequest;
import com.devpulse.backend.github.dto.GitHubAppCallbackRequest;
import com.devpulse.backend.github.dto.GitHubAppCallbackResponse;
import com.devpulse.backend.github.dto.GitHubAppInstallUrlResponse;
import com.devpulse.backend.github.dto.GitHubAppInstallationStatusResponse;
import com.devpulse.backend.github.dto.GitHubAppRepositoryListResponse;
import com.devpulse.backend.github.dto.GitHubRepositoryResponse;
import com.devpulse.backend.github.service.GitHubAppInstallationService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for GitHub App installation initiation, setup callback verification,
 * repository discovery, and verified project repository connection.
 */
@RestController
public class GitHubAppController {

    private final GitHubAppInstallationService installationService;

    public GitHubAppController(GitHubAppInstallationService installationService) {
        this.installationService = installationService;
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/status")
    public ResponseEntity<GitHubAppInstallationStatusResponse> getInstallationStatus(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(installationService.getInstallationStatus(workspaceId, projectId, userId));
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/install-url")
    public ResponseEntity<GitHubAppInstallUrlResponse> initiateInstallation(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(installationService.initiateInstallation(workspaceId, projectId, userId));
    }

    @PostMapping("/api/v1/github/app/callback")
    public ResponseEntity<GitHubAppCallbackResponse> handleCallback(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody GitHubAppCallbackRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(installationService.handleCallback(userId, request));
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/repositories")
    public ResponseEntity<GitHubAppRepositoryListResponse> listAvailableRepositories(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(name = "per_page", defaultValue = "30") int perPage
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(
                installationService.listAvailableRepositories(workspaceId, projectId, userId, page, perPage)
        );
    }

    @PostMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/github/app/connect")
    public ResponseEntity<GitHubRepositoryResponse> connectAppRepository(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody ConnectGitHubAppRepositoryRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(installationService.connectAppRepository(workspaceId, projectId, userId, request));
    }
}
