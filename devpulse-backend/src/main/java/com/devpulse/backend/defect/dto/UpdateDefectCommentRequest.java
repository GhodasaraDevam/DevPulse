package com.devpulse.backend.defect.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request payload to edit a defect comment.
 */
public record UpdateDefectCommentRequest(
        @NotBlank(message = "Comment content is required")
        @Size(max = 10000, message = "Comment content must not exceed 10000 characters")
        String content
) {
}
