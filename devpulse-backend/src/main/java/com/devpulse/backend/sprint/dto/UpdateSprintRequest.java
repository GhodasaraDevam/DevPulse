package com.devpulse.backend.sprint.dto;

import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * Partial-update payload for sprint metadata and dates.
 */
public record UpdateSprintRequest(
        @Size(min = 2, max = 150, message = "Sprint name must be between 2 and 150 characters")
        String name,

        @Size(max = 4000, message = "Goal must not exceed 4000 characters")
        String goal,

        LocalDate startDate,

        LocalDate endDate
) {
}
