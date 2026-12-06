package com.devpulse.backend.issue.attachment.dto;

import java.util.List;

/**
 * Paginated issue attachments metadata response.
 */
public record IssueAttachmentPageResponse(
        List<IssueAttachmentResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
}
