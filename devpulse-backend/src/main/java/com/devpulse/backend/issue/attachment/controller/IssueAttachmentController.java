package com.devpulse.backend.issue.attachment.controller;

import com.devpulse.backend.issue.attachment.dto.AttachmentDownload;
import com.devpulse.backend.issue.attachment.dto.IssueAttachmentPageResponse;
import com.devpulse.backend.issue.attachment.dto.IssueAttachmentResponse;
import com.devpulse.backend.issue.attachment.service.IssueAttachmentService;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * REST controller for authorized issue attachment upload, listing, download, and deletion.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/issues/{issueId}/attachments")
public class IssueAttachmentController {

    private final IssueAttachmentService attachmentService;

    public IssueAttachmentController(IssueAttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<IssueAttachmentResponse> uploadAttachment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @RequestParam("file") MultipartFile file
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        IssueAttachmentResponse response = attachmentService.uploadAttachment(
                workspaceId, projectId, issueId, userId, file
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<IssueAttachmentPageResponse> listAttachments(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(
                attachmentService.listAttachments(workspaceId, projectId, issueId, userId, page, size)
        );
    }

    @GetMapping("/{attachmentId}/download")
    public ResponseEntity<StreamingResponseBody> downloadAttachment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @PathVariable UUID attachmentId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        AttachmentDownload download = attachmentService.downloadAttachment(
                workspaceId, projectId, issueId, attachmentId, userId
        );

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(download.originalFilename(), StandardCharsets.UTF_8)
                .build();

        StreamingResponseBody body = outputStream -> {
            try (InputStream in = download.content()) {
                in.transferTo(outputStream);
            }
        };

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.contentType()))
                .contentLength(download.fileSize())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }

    @DeleteMapping("/{attachmentId}")
    public ResponseEntity<Void> deleteAttachment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @PathVariable UUID attachmentId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        attachmentService.deleteAttachment(workspaceId, projectId, issueId, attachmentId, userId);
        return ResponseEntity.noContent().build();
    }
}
