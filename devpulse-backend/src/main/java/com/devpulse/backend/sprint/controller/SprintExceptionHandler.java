package com.devpulse.backend.sprint.controller;

import com.devpulse.backend.auth.dto.ApiErrorResponse;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.sprint.service.InvalidSprintReferenceException;
import com.devpulse.backend.sprint.service.InvalidSprintTransitionException;
import com.devpulse.backend.sprint.service.SprintConflictException;
import com.devpulse.backend.sprint.service.SprintNotFoundException;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceNotFoundException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Translates sprint and RBAC exceptions into consistent, safe JSON error responses.
 */
@RestControllerAdvice(basePackages = "com.devpulse.backend.sprint")
public class SprintExceptionHandler {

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
            InvalidSprintReferenceException.class
    })
    public ResponseEntity<ApiErrorResponse> handleBadRequest(Exception ex) {
        String message = ex instanceof InvalidSprintReferenceException
                ? ex.getMessage()
                : "Invalid request payload or parameter";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("bad_request", message));
    }

    @ExceptionHandler({
            WorkspaceNotFoundException.class,
            ProjectNotFoundException.class,
            SprintNotFoundException.class,
            IssueNotFoundException.class
    })
    public ResponseEntity<ApiErrorResponse> handleNotFound(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiErrorResponse("not_found", ex.getMessage()));
    }

    @ExceptionHandler(InsufficientWorkspaceRoleException.class)
    public ResponseEntity<ApiErrorResponse> handleForbidden(InsufficientWorkspaceRoleException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(new ApiErrorResponse("forbidden", ex.getMessage()));
    }

    @ExceptionHandler({
            InvalidSprintTransitionException.class,
            SprintConflictException.class
    })
    public ResponseEntity<ApiErrorResponse> handleConflict(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiErrorResponse("conflict", ex.getMessage()));
    }
}
