package com.devpulse.backend.defect.controller;

import com.devpulse.backend.defect.dto.CreateDefectCommentRequest;
import com.devpulse.backend.defect.dto.DefectCommentPageResponse;
import com.devpulse.backend.defect.dto.DefectCommentResponse;
import com.devpulse.backend.defect.dto.UpdateDefectCommentRequest;
import com.devpulse.backend.defect.service.DefectCommentService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for defect comments with internal QA visibility enforcement.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/defects/{defectId}/comments")
public class DefectCommentController {

    private final DefectCommentService commentService;

    public DefectCommentController(DefectCommentService commentService) {
        this.commentService = commentService;
    }

    @PostMapping
    public ResponseEntity<DefectCommentResponse> createComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @Valid @RequestBody CreateDefectCommentRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(commentService.createComment(workspaceId, projectId, defectId, actorUserId, request));
    }

    @GetMapping
    public ResponseEntity<DefectCommentPageResponse> listComments(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(commentService.listComments(workspaceId, projectId, defectId, actorUserId, page, size));
    }

    @PatchMapping("/{commentId}")
    public ResponseEntity<DefectCommentResponse> updateComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @PathVariable UUID commentId,
            @Valid @RequestBody UpdateDefectCommentRequest request
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(
                commentService.updateComment(workspaceId, projectId, defectId, commentId, actorUserId, request)
        );
    }

    @DeleteMapping("/{commentId}")
    public ResponseEntity<Void> deleteComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID defectId,
            @PathVariable UUID commentId
    ) {
        UUID actorUserId = UUID.fromString(jwt.getSubject());
        commentService.deleteComment(workspaceId, projectId, defectId, commentId, actorUserId);
        return ResponseEntity.noContent().build();
    }
}
