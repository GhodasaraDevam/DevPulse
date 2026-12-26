package com.devpulse.backend.workspace.controller;

import com.devpulse.backend.auth.dto.ApiErrorResponse;
import com.devpulse.backend.defect.service.DefectConflictException;
import com.devpulse.backend.workspace.service.DuplicateWorkspaceMemberException;
import com.devpulse.backend.workspace.service.FinalAdminException;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.UserNotFoundException;
import com.devpulse.backend.workspace.service.WorkspaceMemberNotFoundException;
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
 * Translates workspace and RBAC exceptions into consistent, safe JSON error responses.
 */
@RestControllerAdvice(basePackages = "com.devpulse.backend.workspace")
public class WorkspaceExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> details = new LinkedHashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            details.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("validation_error", "Request validation failed", details));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableMessage(HttpMessageNotReadableException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("bad_request", "Invalid request payload"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("bad_request", "Invalid request parameter"));
    }

    @ExceptionHandler({
            WorkspaceNotFoundException.class,
            UserNotFoundException.class,
            WorkspaceMemberNotFoundException.class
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
            DuplicateWorkspaceMemberException.class,
            FinalAdminException.class,
            DefectConflictException.class
    })
    public ResponseEntity<ApiErrorResponse> handleConflict(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ApiErrorResponse("conflict", ex.getMessage()));
    }
}
