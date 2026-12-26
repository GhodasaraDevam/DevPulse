package com.devpulse.backend.defect.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Dedicated assignment payload for updating developer assignee and/or QA owner.
 */
public record AssignDefectRequest(
        @NotNull(message = "Version is required for optimistic locking")
        Long version,

        UUID assigneeId,

        boolean clearAssignee,

        UUID qaOwnerId,

        boolean clearQaOwner
) {
}
