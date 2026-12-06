package com.devpulse.backend.auth.dto;

/**
 * Authentication response containing the short-lived JWT access token and safe user summary.
 */
public record AuthResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        UserSummaryResponse user
) {
}
