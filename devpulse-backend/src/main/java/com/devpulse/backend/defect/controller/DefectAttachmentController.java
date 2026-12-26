package com.devpulse.backend.defect.controller;

import com.devpulse.backend.defect.dto.DefectAttachmentPageResponse;
import com.devpulse.backend.defect.dto.DefectAttachmentResponse;
import com.devpulse.backend.defect.entity.EvidenceCategory;
import com.devpulse.backend.defect.service.DefectAttachmentService;
import com.devpulse.backend.issue.attachment.dto.AttachmentDownload;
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
 * REST controller for defect evidence uploads, listing, streaming download, and soft deletion.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/defects/{defectId}/attachments")
public class DefectAttachmentController {

    private final DefectAttachmentService attachmentService;

    public DefectAttachmentController(DefectAttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DefectAttachmentResponse> uploadAttachment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @RequestParam(value = "evidenceCategory", defaultValue = "REPRO_EVIDENCE") EvidenceCategory evidenceCategory,
            @RequestParam("file") MultipartFile file
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        DefectAttachmentResponse response = attachmentService.uploadAttachment(
                workspaceId, projectId, defectId, actorUserId, evidenceCategory, file
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<DefectAttachmentPageResponse> listAttachments(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @RequestParam(required = false) EvidenceCategory evidenceCategory,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(attachmentService.listAttachments(
                workspaceId, projectId, defectId, actorUserId, evidenceCategory, page, size
        ));
    }

    @GetMapping("/{attachmentId}/download")
    public ResponseEntity<StreamingResponseBody> downloadAttachment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @PathVariable UUID attachmentId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        AttachmentDownload download = attachmentService.downloadAttachment(
                workspaceId, projectId, defectId, attachmentId, actorUserId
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
            @PathVariable UUID defectId,
            @PathVariable UUID attachmentId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        attachmentService.deleteAttachment(workspaceId, projectId, defectId, attachmentId, actorUserId);
        return ResponseEntity.noContent().build();
    }
}
