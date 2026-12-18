package com.devpulse.backend.issue.attachment.controller;

import com.devpulse.backend.issue.attachment.dto.StorageCleanupRetryResponse;
import com.devpulse.backend.issue.attachment.dto.StorageCleanupTaskPageResponse;
import com.devpulse.backend.issue.attachment.dto.StorageOrphanScanResponse;
import com.devpulse.backend.issue.attachment.service.StorageCleanupAdminService;
import com.devpulse.backend.issue.attachment.service.StorageOrphanScanService;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Workspace ADMIN-only REST controller for inspecting and retrying FAILED storage cleanup tasks.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/storage-cleanup")
public class StorageCleanupAdminController {

    private final StorageCleanupAdminService adminService;
    private final StorageOrphanScanService orphanScanService;

    public StorageCleanupAdminController(
            StorageCleanupAdminService adminService,
            StorageOrphanScanService orphanScanService
    ) {
        this.adminService = adminService;
        this.orphanScanService = orphanScanService;
    }

    @GetMapping("/failed")
    public ResponseEntity<StorageCleanupTaskPageResponse> listFailedTasks(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(adminService.listFailedTasks(workspaceId, userId, page, size));
    }

    @PostMapping("/tasks/{taskId}/retry")
    public ResponseEntity<StorageCleanupRetryResponse> retryFailedTask(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID taskId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(adminService.retryFailedTask(workspaceId, taskId, userId));
    }

    @GetMapping("/orphans")
    public ResponseEntity<StorageOrphanScanResponse> scanOrphans(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) String continuationToken,
            @RequestParam(defaultValue = "50") int maxKeys
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(orphanScanService.scanOrphans(workspaceId, userId, continuationToken, maxKeys));
    }
}
