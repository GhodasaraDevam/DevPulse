package com.devpulse.backend.defect.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Payload to archive or restore a defect with optimistic locking.
 */
public record ArchiveDefectRequest(
        @NotNull(message = "Version is required for optimistic locking")
        Long version,

        @Size(max = 2000, message = "Archive reason must not exceed 2000 characters")
        String reason
) {
}
