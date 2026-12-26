package com.devpulse.backend.defect.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Safe representation of a defect comment with author snapshot.
 */
public record DefectCommentResponse(
        UUID id,
        UUID defectId,
        UUID authorId,
        String authorNameSnapshot,
        String content,
        boolean internal,
        Instant createdAt,
        Instant updatedAt
) {
}
