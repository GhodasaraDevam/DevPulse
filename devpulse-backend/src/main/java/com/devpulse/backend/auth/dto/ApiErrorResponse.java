package com.devpulse.backend.auth.dto;

import java.util.Map;

/**
 * Standardized error response payload for authentication and validation failures.
 */
public record ApiErrorResponse(
        String error,
        String message,
        Map<String, String> details
) {
    public ApiErrorResponse(String error, String message) {
        this(error, message, Map.of());
    }
}
