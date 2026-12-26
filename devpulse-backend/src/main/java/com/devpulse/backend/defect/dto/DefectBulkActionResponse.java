package com.devpulse.backend.defect.dto;

import java.util.List;
import java.util.UUID;

/**
 * Exact per-item outcome of a bulk defect operation.
 */
public record DefectBulkActionResponse(
        int total,
        int succeeded,
        int failed,
        List<ItemResult> results
) {
    public record ItemResult(
            UUID defectId,
            String status,
            String errorCode,
            String message,
            Long newVersion
    ) {
        public static ItemResult success(UUID defectId, Long newVersion) {
            return new ItemResult(defectId, "SUCCESS", null, null, newVersion);
        }

        public static ItemResult failure(UUID defectId, String errorCode, String message) {
            return new ItemResult(defectId, "FAILED", errorCode, message, null);
        }
    }
}
