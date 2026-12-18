package com.devpulse.backend.issue.attachment.dto;

import java.util.List;

public record StorageCleanupTaskPageResponse(
        List<StorageCleanupTaskSummaryResponse> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
