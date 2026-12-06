package com.devpulse.backend.project.dto;

import jakarta.validation.constraints.Size;

/**
 * Partial update payload for project name and description.
 */
public record UpdateProjectRequest(
        @Size(min = 2, max = 150, message = "Project name must be between 2 and 150 characters")
        String name,

        @Size(max = 4000, message = "Description must not exceed 4000 characters")
        String description
) {
}
