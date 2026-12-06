package com.devpulse.backend.project.dto;

import com.devpulse.backend.project.entity.ProjectStatus;
import jakarta.validation.constraints.NotNull;

/**
 * Request payload to update a project's lifecycle status.
 */
public record UpdateProjectStatusRequest(
        @NotNull(message = "Project status is required")
        ProjectStatus status
) {
}
