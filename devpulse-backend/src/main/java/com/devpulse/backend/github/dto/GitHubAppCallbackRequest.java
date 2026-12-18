package com.devpulse.backend.github.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Authenticated callback payload submitted by the frontend after GitHub App setup redirect.
 */
public record GitHubAppCallbackRequest(
        @NotBlank(message = "State token is required")
        @Size(max = 256, message = "State token must not exceed 256 characters")
        String state,

        @Positive(message = "Installation ID must be positive")
        Long installationId,

        @NotBlank(message = "Setup action is required")
        @Size(max = 50, message = "Setup action must not exceed 50 characters")
        String setupAction
) {
}
