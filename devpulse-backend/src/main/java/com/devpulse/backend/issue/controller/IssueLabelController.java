package com.devpulse.backend.issue.controller;

import com.devpulse.backend.issue.dto.CreateIssueLabelRequest;
import com.devpulse.backend.issue.dto.IssueLabelResponse;
import com.devpulse.backend.issue.dto.UpdateIssueLabelRequest;
import com.devpulse.backend.issue.service.IssueLabelService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for workspace-scoped issue label management.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/labels")
public class IssueLabelController {

    private final IssueLabelService issueLabelService;

    public IssueLabelController(IssueLabelService issueLabelService) {
        this.issueLabelService = issueLabelService;
    }

    @PostMapping
    public ResponseEntity<IssueLabelResponse> createLabel(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @Valid @RequestBody CreateIssueLabelRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(issueLabelService.createLabel(workspaceId, userId, request));
    }

    @GetMapping
    public ResponseEntity<List<IssueLabelResponse>> listLabels(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(issueLabelService.listLabels(workspaceId, userId));
    }

    @PatchMapping("/{labelId}")
    public ResponseEntity<IssueLabelResponse> updateLabel(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID labelId,
            @Valid @RequestBody UpdateIssueLabelRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(issueLabelService.updateLabel(workspaceId, labelId, userId, request));
    }

    @DeleteMapping("/{labelId}")
    public ResponseEntity<Void> deleteLabel(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID labelId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        issueLabelService.deleteLabel(workspaceId, labelId, userId);
        return ResponseEntity.noContent().build();
    }
}
