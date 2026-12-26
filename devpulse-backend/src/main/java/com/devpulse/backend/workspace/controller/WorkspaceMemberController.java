package com.devpulse.backend.workspace.controller;

import com.devpulse.backend.workspace.dto.AddWorkspaceMemberRequest;
import com.devpulse.backend.workspace.dto.UpdateWorkspaceMemberQaRoleRequest;
import com.devpulse.backend.workspace.dto.UpdateWorkspaceMemberRoleRequest;
import com.devpulse.backend.workspace.dto.WorkspaceMemberResponse;
import com.devpulse.backend.workspace.service.WorkspaceService;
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
 * REST controller for workspace membership listing, addition, role updates, and removal.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/members")
public class WorkspaceMemberController {

    private final WorkspaceService workspaceService;

    public WorkspaceMemberController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @GetMapping
    public ResponseEntity<List<WorkspaceMemberResponse>> listMembers(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(workspaceService.listMembers(workspaceId, actorUserId));
    }

    @PostMapping
    public ResponseEntity<WorkspaceMemberResponse> addMember(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @Valid @RequestBody AddWorkspaceMemberRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(workspaceService.addMember(workspaceId, actorUserId, request));
    }

    @PatchMapping("/{userId}/role")
    public ResponseEntity<WorkspaceMemberResponse> updateMemberRole(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateWorkspaceMemberRoleRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(workspaceService.updateMemberRole(workspaceId, actorUserId, userId, request));
    }

    @PatchMapping("/{userId}/qa-role")
    public ResponseEntity<WorkspaceMemberResponse> updateMemberQaRole(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateWorkspaceMemberQaRoleRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(workspaceService.updateMemberQaRole(workspaceId, actorUserId, userId, request));
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> removeMember(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID userId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        workspaceService.removeMember(workspaceId, actorUserId, userId);
        return ResponseEntity.noContent().build();
    }
}
