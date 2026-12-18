package com.devpulse.backend.github.controller;

import com.devpulse.backend.github.dto.GitHubWebhookHealthResponse;
import com.devpulse.backend.github.dto.GitHubWebhookRetryResponse;
import com.devpulse.backend.github.service.GitHubWebhookObservabilityService;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for project-scoped GitHub webhook delivery health and controlled retries.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/github")
public class GitHubWebhookObservabilityController {

    private final GitHubWebhookObservabilityService observabilityService;

    public GitHubWebhookObservabilityController(GitHubWebhookObservabilityService observabilityService) {
        this.observabilityService = observabilityService;
    }

    @GetMapping("/webhook-health")
    public ResponseEntity<GitHubWebhookHealthResponse> getWebhookHealth(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(observabilityService.getWebhookHealth(workspaceId, projectId, userId));
    }

    @PostMapping("/deliveries/{deliveryId}/retry")
    public ResponseEntity<GitHubWebhookRetryResponse> retryDelivery(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID deliveryId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(
                observabilityService.retryFailedDelivery(workspaceId, projectId, deliveryId, userId)
        );
    }
}
