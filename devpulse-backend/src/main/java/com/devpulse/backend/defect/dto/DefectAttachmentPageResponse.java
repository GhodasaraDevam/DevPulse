package com.devpulse.backend.defect.dto;

import java.util.List;

/**
 * Paginated defect attachments response.
 */
public record DefectAttachmentPageResponse(
        List<DefectAttachmentResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
