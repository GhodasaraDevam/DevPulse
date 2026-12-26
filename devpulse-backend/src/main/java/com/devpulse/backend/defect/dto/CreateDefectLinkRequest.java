package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.DefectLinkType;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Request payload to link one defect to another defect.
 */
public record CreateDefectLinkRequest(
        @NotNull(message = "Target defect ID is required")
        UUID targetDefectId,

        @NotNull(message = "Link type is required")
        DefectLinkType linkType
) {
}
