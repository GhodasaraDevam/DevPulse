package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.DefectProposedResolutionType;
import com.devpulse.backend.defect.entity.DefectStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Explicit lifecycle state-transition payload with optimistic locking and guard fields.
 */
public record DefectTransitionRequest(
        @NotNull(message = "Version is required for optimistic locking")
        Long version,

        @NotNull(message = "Target status is required")
        DefectStatus targetStatus,

        @Size(max = 5000, message = "Reason must not exceed 5000 characters")
        String reason,

        @Size(max = 10000, message = "Resolution notes must not exceed 10000 characters")
        String resolutionNotes,

        @Size(max = 100, message = "Fixed in build must not exceed 100 characters")
        String fixedInBuild,

        DefectProposedResolutionType proposedResolutionType,

        UUID duplicateOfDefectId,

        UUID assigneeId,

        UUID qaOwnerId
) {
}
