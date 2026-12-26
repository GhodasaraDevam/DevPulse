package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.EvidenceCategory;
import java.time.Instant;
import java.util.UUID;

/**
 * Safe representation of defect evidence attachment metadata.
 */
public record DefectAttachmentResponse(
        UUID id,
        UUID defectId,
        UUID uploadedById,
        String uploadedByNameSnapshot,
        String originalFilename,
        String contentType,
        long fileSize,
        String checksumSha256,
        EvidenceCategory evidenceCategory,
        Instant createdAt
) {
}
