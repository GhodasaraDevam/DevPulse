package com.devpulse.backend.defect.controller;

import com.devpulse.backend.auth.dto.ApiErrorResponse;
import com.devpulse.backend.defect.service.DefectAttachmentNotFoundException;
import com.devpulse.backend.defect.service.DefectCommentNotFoundException;
import com.devpulse.backend.defect.service.DefectConflictException;
import com.devpulse.backend.defect.service.DefectLinkNotFoundException;
import com.devpulse.backend.defect.service.DefectNotFoundException;
import com.devpulse.backend.defect.service.DefectVersionConflictException;
import com.devpulse.backend.defect.service.InvalidDefectReferenceException;
import com.devpulse.backend.defect.service.InvalidDefectTransitionException;
import com.devpulse.backend.issue.attachment.service.AttachmentOwnershipException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.issue.attachment.service.InvalidAttachmentException;
import com.devpulse.backend.issue.comment.service.CommentOwnershipException;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceNotFoundException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/**
 * Translates QA defect exceptions into consistent, safe JSON error responses.
 */
@RestControllerAdvice(basePackages = "com.devpulse.backend.defect")
public class DefectExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> details = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            details.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("validation_error", "Request validation failed", details));
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            IllegalArgumentException.class,
            InvalidDefectReferenceException.class,
            InvalidAttachmentException.class,
            MaxUploadSizeExceededException.class,
            MissingServletRequestPartException.class
    })
    public ResponseEntity<ApiErrorResponse> handleBadRequest(Exception ex) {
        String message;
        if (ex instanceof IllegalArgumentException
                || ex instanceof InvalidDefectReferenceException
                || ex instanceof InvalidAttachmentException) {
            message = ex.getMessage();
        } else if (ex instanceof MaxUploadSizeExceededException) {
            message = "Attachment exceeds maximum allowed size";
        } else if (ex instanceof MissingServletRequestPartException) {
            message = "Required file part is missing";
        } else {
            message = "Invalid request payload or parameter";
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("bad_request", message));
    }

    @ExceptionHandler({
            WorkspaceNotFoundException.class,
            ProjectNotFoundException.class,
            DefectNotFoundException.class,
            DefectCommentNotFoundException.class,
            DefectAttachmentNotFoundException.class,
            DefectLinkNotFoundException.class
    })
    public ResponseEntity<ApiErrorResponse> handleNotFound(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiErrorResponse("not_found", ex.getMessage()));
    }

    @ExceptionHandler({
            InsufficientWorkspaceRoleException.class,
            CommentOwnershipException.class,
            AttachmentOwnershipException.class
    })
    public ResponseEntity<ApiErrorResponse> handleForbidden(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(new ApiErrorResponse("forbidden", ex.getMessage()));
    }

    @ExceptionHandler(DefectVersionConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleVersionConflict(DefectVersionConflictException ex) {
        Map<String, String> details = new LinkedHashMap<>();
        if (ex.getCurrentVersion() != null) {
            details.put("currentVersion", String.valueOf(ex.getCurrentVersion()));
        }
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiErrorResponse("version_conflict", ex.getMessage(), details));
    }

    @ExceptionHandler({
            InvalidDefectTransitionException.class,
            DefectConflictException.class,
            ObjectOptimisticLockingFailureException.class
    })
    public ResponseEntity<ApiErrorResponse> handleConflict(RuntimeException ex) {
        String message = ex instanceof ObjectOptimisticLockingFailureException
                ? "Defect was modified by another request; reload and retry with the latest version"
                : ex.getMessage();
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiErrorResponse("conflict", message));
    }

    @ExceptionHandler(AttachmentStorageException.class)
    public ResponseEntity<ApiErrorResponse> handleStorageUnavailable(AttachmentStorageException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiErrorResponse("storage_error", "Attachment storage is temporarily unavailable"));
    }
}
