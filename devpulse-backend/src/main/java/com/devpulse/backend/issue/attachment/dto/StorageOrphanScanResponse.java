package com.devpulse.backend.issue.attachment.dto;

import java.util.List;

public record StorageOrphanScanResponse(
        List<StorageOrphanCandidateResponse> orphans,
        int scannedObjects,
        boolean truncated,
        String nextContinuationToken,
        boolean complete,
        String scanStatus
) {
}
