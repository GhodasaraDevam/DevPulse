package com.devpulse.backend.issue.attachment.dto;

import java.time.Instant;

public record StorageOrphanCandidateResponse(
        String storageKey,
        long sizeBytes,
        Instant lastModified,
        boolean cleanupTaskExists
) {
}
