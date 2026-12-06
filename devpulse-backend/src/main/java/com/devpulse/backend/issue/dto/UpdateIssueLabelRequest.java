package com.devpulse.backend.issue.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Partial-update payload for a workspace-scoped issue label.
 */
public record UpdateIssueLabelRequest(
        @Size(min = 1, max = 50, message = "Label name must be between 1 and 50 characters")
        String name,

        @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "Color must be a 6-digit hex code like #FF5733")
        String color
) {
}
