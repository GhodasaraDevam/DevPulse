package com.devpulse.backend.issue.comment.controller;

import com.devpulse.backend.issue.comment.dto.CreateIssueCommentRequest;
import com.devpulse.backend.issue.comment.dto.IssueCommentPageResponse;
import com.devpulse.backend.issue.comment.dto.IssueCommentResponse;
import com.devpulse.backend.issue.comment.dto.UpdateIssueCommentRequest;
import com.devpulse.backend.issue.comment.service.IssueCommentService;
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
 * REST controller for issue comments.
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/projects/{projectId}/issues/{issueId}/comments")
public class IssueCommentController {

    private final IssueCommentService commentService;

    public IssueCommentController(IssueCommentService commentService) {
        this.commentService = commentService;
    }

    @PostMapping
    public ResponseEntity<IssueCommentResponse> createComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @Valid @RequestBody CreateIssueCommentRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(commentService.createComment(workspaceId, projectId, issueId, userId, request));
    }

    @GetMapping
    public ResponseEntity<IssueCommentPageResponse> listComments(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(commentService.listComments(workspaceId, projectId, issueId, userId, page, size));
    }

    @PatchMapping("/{commentId}")
    public ResponseEntity<IssueCommentResponse> updateComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @PathVariable UUID commentId,
            @Valid @RequestBody UpdateIssueCommentRequest request
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        return ResponseEntity.ok(commentService.updateComment(
                workspaceId, projectId, issueId, commentId, userId, request
        ));
    }

    @DeleteMapping("/{commentId}")
    public ResponseEntity<Void> deleteComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID workspaceId,
            @PathVariable UUID projectId,
            @PathVariable UUID issueId,
            @PathVariable UUID commentId
    ) {
        UUID userId = UUID.fromString(jwt.getSubject());
        commentService.deleteComment(workspaceId, projectId, issueId, commentId, userId);
        return ResponseEntity.noContent().build();
    }
}
