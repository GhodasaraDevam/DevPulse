package com.devpulse.backend.auth.dto;

import java.util.UUID;

/**
 * Safe public representation of an authenticated user.
 */
public record UserSummaryResponse(
        UUID id,
        String fullName,
        String email
) {
}
