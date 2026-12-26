package com.devpulse.backend.defect.dto;

import java.util.List;

/**
 * Paginated defect audit activity response.
 */
public record DefectActivityPageResponse(
        List<DefectActivityResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
