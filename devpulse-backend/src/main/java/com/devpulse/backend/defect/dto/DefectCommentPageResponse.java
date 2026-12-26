package com.devpulse.backend.defect.dto;

import java.util.List;

/**
 * Paginated defect comments response.
 */
public record DefectCommentPageResponse(
        List<DefectCommentResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
