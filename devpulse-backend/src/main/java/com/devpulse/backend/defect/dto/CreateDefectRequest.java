package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectSeverity;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Request payload to create a new QA defect inside a project.
 */
public record CreateDefectRequest(
        @NotBlank(message = "Defect title is required")
        @Size(min = 3, max = 250, message = "Title must be between 3 and 250 characters")
        String title,

        @Size(max = 10000, message = "Description must not exceed 10000 characters")
        String description,

        @Size(max = 120, message = "Module must not exceed 120 characters")
        String module,

        DefectEnvironment environment,

        @Size(max = 255, message = "Environment details must not exceed 255 characters")
        String environmentDetails,

        @NotBlank(message = "Found in build is required")
        @Size(max = 100, message = "Found in build must not exceed 100 characters")
        String foundInBuild,

        @NotBlank(message = "Steps to reproduce are required")
        @Size(max = 10000, message = "Steps to reproduce must not exceed 10000 characters")
        String stepsToReproduce,

        @NotBlank(message = "Expected result is required")
        @Size(max = 5000, message = "Expected result must not exceed 5000 characters")
        String expectedResult,

        @NotBlank(message = "Actual result is required")
        @Size(max = 5000, message = "Actual result must not exceed 5000 characters")
        String actualResult,

        @NotNull(message = "Severity is required")
        DefectSeverity severity,

        @NotNull(message = "Priority is required")
        DefectPriority priority,

        UUID linkedIssueId,

        LocalDate dueDate,

        List<UUID> labelIds
) {
}
