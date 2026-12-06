package com.devpulse.backend.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request payload to create a new project within a workspace.
 */
public record CreateProjectRequest(
        @NotBlank(message = "Project name is required")
        @Size(min = 2, max = 150, message = "Project name must be between 2 and 150 characters")
        String name,

        @NotBlank(message = "Project key is required")
        @Size(min = 2, max = 20, message = "Project key must be between 2 and 20 characters")
        @Pattern(
                regexp = "^[A-Za-z0-9-]+$",
                message = "Project key may only contain letters, numbers, and hyphens"
        )
        String projectKey,

        @Size(max = 4000, message = "Description must not exceed 4000 characters")
        String description
) {
}
