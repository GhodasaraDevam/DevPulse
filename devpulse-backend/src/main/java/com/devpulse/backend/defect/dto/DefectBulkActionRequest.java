package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectSeverity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Bulk operation request capped at 50 defect items.
 * Each item is processed independently with its own optimistic-lock version check.
 */
public record DefectBulkActionRequest(
        @NotNull(message = "Bulk action is required")
        DefectBulkActionType action,

        @NotEmpty(message = "At least one defect item is required")
        @Size(max = 50, message = "Bulk operations support at most 50 defects per request")
        @Valid
        List<Item> items,

        UUID assigneeId,
        UUID qaOwnerId,
        DefectPriority priority,
        DefectSeverity severity,
        @Size(max = 10000, message = "Resolution notes must not exceed 10000 characters")
        String resolutionNotes,
        @Size(max = 5000, message = "Reason must not exceed 5000 characters")
        String reason
) {
    public record Item(
            @NotNull(message = "Defect ID is required")
            UUID defectId,
            @NotNull(message = "Version is required")
            Long version
    ) {
    }
}
