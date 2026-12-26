package com.devpulse.backend.defect.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request payload to create a defect comment.
 */
public record CreateDefectCommentRequest(
        @NotBlank(message = "Comment content is required")
        @Size(max = 10000, message = "Comment content must not exceed 10000 characters")
        String content,

        boolean internal
) {
}
