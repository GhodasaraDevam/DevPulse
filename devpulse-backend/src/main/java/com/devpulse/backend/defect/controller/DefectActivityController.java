package com.devpulse.backend.defect.controller;

import com.devpulse.backend.defect.dto.DefectActivityPageResponse;
import com.devpulse.backend.defect.entity.DefectActivityType;
import com.devpulse.backend.defect.service.DefectActivityQueryService;
import java.time.Instant;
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
 * REST controller for querying the immutable defect audit trail.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/defects/{defectId}/activities")
public class DefectActivityController {

    private final DefectActivityQueryService activityQueryService;

    public DefectActivityController(DefectActivityQueryService activityQueryService) {
        this.activityQueryService = activityQueryService;
    }

    @GetMapping
    public ResponseEntity<DefectActivityPageResponse> listActivities(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @RequestParam(required = false) DefectActivityType activityType,
            @RequestParam(required = false) String fieldName,
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(activityQueryService.listActivities(
                workspaceId, projectId, defectId, actorUserId, activityType, fieldName, actorId, from, to, page, size
        ));
    }
}
