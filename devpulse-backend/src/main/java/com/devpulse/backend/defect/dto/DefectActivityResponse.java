package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.DefectActivityType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Immutable audit trail entry response for a defect.
 */
public record DefectActivityResponse(
        UUID id,
        UUID defectId,
        UUID actorId,
        String actorNameSnapshot,
        String actorRoleSnapshot,
        DefectActivityType activityType,
        String fieldName,
        Map<String, Object> previousValue,
        Map<String, Object> newValue,
        String reason,
        String description,
        Map<String, Object> metadata,
        String requestId,
        Instant createdAt
) {
}
