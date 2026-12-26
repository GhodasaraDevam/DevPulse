package com.devpulse.backend.defect.controller;

import com.devpulse.backend.defect.dto.ArchiveDefectRequest;
import com.devpulse.backend.defect.dto.AssignDefectRequest;
import com.devpulse.backend.defect.dto.CreateDefectLinkRequest;
import com.devpulse.backend.defect.dto.CreateDefectRequest;
import com.devpulse.backend.defect.dto.DefectBulkActionRequest;
import com.devpulse.backend.defect.dto.DefectBulkActionResponse;
import com.devpulse.backend.defect.dto.DefectLinkResponse;
import com.devpulse.backend.defect.dto.DefectPageResponse;
import com.devpulse.backend.defect.dto.DefectResponse;
import com.devpulse.backend.defect.dto.DefectTransitionRequest;
import com.devpulse.backend.defect.dto.UpdateDefectRequest;
import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectResolutionType;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.defect.service.DefectBulkService;
import com.devpulse.backend.defect.service.DefectExportService;
import com.devpulse.backend.defect.service.DefectService;
import jakarta.validation.Valid;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * REST controller for the workspace-wide QA Bug Register, project-scoped defect lifecycle,
 * duplicate/general links, archival, bulk actions, and streaming CSV export.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
public class DefectController {

    private final DefectService defectService;
    private final DefectBulkService bulkService;
    private final DefectExportService exportService;

    public DefectController(
            DefectService defectService,
            DefectBulkService bulkService,
            DefectExportService exportService
    ) {
        this.defectService = defectService;
        this.bulkService = bulkService;
        this.exportService = exportService;
    }

    @GetMapping("/defects")
    public ResponseEntity<DefectPageResponse> listDefects(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) Set<UUID> projectIds,
            @RequestParam(required = false) Set<DefectStatus> statuses,
            @RequestParam(required = false) Set<DefectSeverity> severities,
            @RequestParam(required = false) Set<DefectPriority> priorities,
            @RequestParam(required = false) Set<DefectEnvironment> environments,
            @RequestParam(required = false) Set<DefectResolutionType> resolutionTypes,
            @RequestParam(required = false) Set<String> modules,
            @RequestParam(required = false) Set<UUID> labelIds,
            @RequestParam(required = false) UUID reporterId,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) UUID qaOwnerId,
            @RequestParam(required = false) Boolean unassigned,
            @RequestParam(required = false) String foundInBuild,
            @RequestParam(required = false) String fixedInBuild,
            @RequestParam(required = false) Boolean isReopened,
            @RequestParam(defaultValue = "false") boolean includeArchived,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) LocalDate dueBefore,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 25, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.listDefects(
                workspaceId, actorUserId, projectIds, statuses, severities, priorities,
                environments, resolutionTypes, modules, labelIds, reporterId, assigneeId,
                qaOwnerId, unassigned, foundInBuild, fixedInBuild, isReopened, includeArchived,
                createdFrom, createdTo, dueBefore, search, pageable
        ));
    }

    @GetMapping("/defects/{defectId}")
    public ResponseEntity<DefectResponse> getDefectByWorkspace(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID defectId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.getDefectByWorkspace(workspaceId, defectId, actorUserId));
    }

    @PostMapping("/defects/bulk")
    public ResponseEntity<DefectBulkActionResponse> bulkAction(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @Valid @RequestBody DefectBulkActionRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(bulkService.executeBulk(workspaceId, actorUserId, request));
    }

    @GetMapping(value = "/defects/export", produces = "text/csv")
    public ResponseEntity<StreamingResponseBody> exportDefectsCsv(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) Set<UUID> projectIds,
            @RequestParam(required = false) Set<DefectStatus> statuses,
            @RequestParam(required = false) Set<DefectSeverity> severities,
            @RequestParam(required = false) Set<DefectPriority> priorities,
            @RequestParam(required = false) Set<DefectEnvironment> environments,
            @RequestParam(required = false) Set<DefectResolutionType> resolutionTypes,
            @RequestParam(required = false) Set<String> modules,
            @RequestParam(required = false) Set<UUID> labelIds,
            @RequestParam(required = false) UUID reporterId,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) UUID qaOwnerId,
            @RequestParam(required = false) Boolean unassigned,
            @RequestParam(required = false) String foundInBuild,
            @RequestParam(required = false) String fixedInBuild,
            @RequestParam(required = false) Boolean isReopened,
            @RequestParam(defaultValue = "false") boolean includeArchived,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) LocalDate dueBefore,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 100, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        StreamingResponseBody body = outputStream -> exportService.streamCsv(
                outputStream, workspaceId, actorUserId, projectIds, statuses, severities, priorities,
                environments, resolutionTypes, modules, labelIds, reporterId, assigneeId, qaOwnerId,
                unassigned, foundInBuild, fixedInBuild, isReopened, includeArchived, createdFrom,
                createdTo, dueBefore, search, pageable.getSort()
        );
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"defects-export.csv\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }

    @PostMapping("/projects/{projectId}/defects")
    public ResponseEntity<DefectResponse> createDefect(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @Valid @RequestBody CreateDefectRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(defectService.createDefect(workspaceId, projectId, actorUserId, request));
    }

    @GetMapping("/projects/{projectId}/defects/{defectId}")
    public ResponseEntity<DefectResponse> getDefect(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.getDefect(workspaceId, projectId, defectId, actorUserId));
    }

    @PatchMapping("/projects/{projectId}/defects/{defectId}")
    public ResponseEntity<DefectResponse> updateDefect(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @Valid @RequestBody UpdateDefectRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.updateDefect(workspaceId, projectId, defectId, actorUserId, request));
    }

    @PatchMapping("/projects/{projectId}/defects/{defectId}/assign")
    public ResponseEntity<DefectResponse> assignDefect(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @Valid @RequestBody AssignDefectRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.assignDefect(workspaceId, projectId, defectId, actorUserId, request));
    }

    @PostMapping("/projects/{projectId}/defects/{defectId}/transitions")
    public ResponseEntity<DefectResponse> transitionDefect(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @Valid @RequestBody DefectTransitionRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.transitionDefect(workspaceId, projectId, defectId, actorUserId, request));
    }

    @PostMapping("/projects/{projectId}/defects/{defectId}/archive")
    public ResponseEntity<DefectResponse> archiveDefect(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @Valid @RequestBody ArchiveDefectRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.archiveDefect(workspaceId, projectId, defectId, actorUserId, request));
    }

    @PostMapping("/projects/{projectId}/defects/{defectId}/restore")
    public ResponseEntity<DefectResponse> restoreDefect(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @Valid @RequestBody ArchiveDefectRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.restoreDefect(workspaceId, projectId, defectId, actorUserId, request));
    }

    @GetMapping("/projects/{projectId}/defects/{defectId}/links")
    public ResponseEntity<List<DefectLinkResponse>> listLinks(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(defectService.listLinks(workspaceId, projectId, defectId, actorUserId));
    }

    @PostMapping("/projects/{projectId}/defects/{defectId}/links")
    public ResponseEntity<DefectLinkResponse> createLink(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @Valid @RequestBody CreateDefectLinkRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(defectService.createLink(workspaceId, projectId, defectId, actorUserId, request));
    }

    @DeleteMapping("/projects/{projectId}/defects/{defectId}/links/{linkId}")
    public ResponseEntity<Void> deleteLink(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @PathVariable UUID linkId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        defectService.deleteLink(workspaceId, projectId, defectId, linkId, actorUserId);
        return ResponseEntity.noContent().build();
    }
}
