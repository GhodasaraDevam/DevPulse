package com.devpulse.backend.issue.attachment.dto;

import java.io.InputStream;

/**
 * Streaming payload wrapper for authorized attachment downloads.
 */
public record AttachmentDownload(
        String originalFilename,
        String contentType,
        long fileSize,
        InputStream content
) {
}
