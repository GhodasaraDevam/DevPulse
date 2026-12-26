package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.DefectLinkType;
import java.time.Instant;
import java.util.UUID;

/**
 * Representation of a directional relationship between two defects.
 */
public record DefectLinkResponse(
        UUID id,
        UUID sourceDefectId,
        String sourceDefectKey,
        UUID targetDefectId,
        String targetDefectKey,
        DefectLinkType linkType,
        UUID createdById,
        String createdByNameSnapshot,
        Instant createdAt
) {
}
