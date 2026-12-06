package com.devpulse.backend.sprint.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/**
 * Request payload to create a new sprint in PLANNED status.
 */
public record CreateSprintRequest(
        @NotBlank(message = "Sprint name is required")
        @Size(min = 2, max = 150, message = "Sprint name must be between 2 and 150 characters")
        String name,

        @Size(max = 4000, message = "Goal must not exceed 4000 characters")
        String goal,

        @NotNull(message = "Start date is required")
        LocalDate startDate,

        @NotNull(message = "End date is required")
        LocalDate endDate
) {
}
