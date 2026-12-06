package com.devpulse.backend.kanban.controller;

import com.devpulse.backend.auth.dto.ApiErrorResponse;
import com.devpulse.backend.issue.service.IssueLabelNotFoundException;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.sprint.service.SprintNotFoundException;
import com.devpulse.backend.workspace.service.WorkspaceNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Translates Kanban board exceptions into consistent, safe JSON error responses.
 */
@RestControllerAdvice(basePackages = "com.devpulse.backend.kanban")
public class KanbanExceptionHandler {

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleBadRequest(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse("bad_request", "Invalid request parameter"));
    }

    @ExceptionHandler({
            WorkspaceNotFoundException.class,
            ProjectNotFoundException.class,
            SprintNotFoundException.class,
            IssueLabelNotFoundException.class
    })
    public ResponseEntity<ApiErrorResponse> handleNotFound(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiErrorResponse("not_found", ex.getMessage()));
    }
}
