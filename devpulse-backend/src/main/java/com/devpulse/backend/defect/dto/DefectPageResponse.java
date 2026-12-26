package com.devpulse.backend.defect.dto;

import java.util.List;

/**
 * Paginated bug register response.
 */
public record DefectPageResponse(
        List<DefectResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
