package com.devpulse.backend.workspace.entity;

/**
 * Explicit QA defect-management role assigned to a workspace member.
 *
 * <p>{@code ADMIN} is intentionally excluded from this enum: only workspace role
 * {@link WorkspaceRole#ADMIN} grants implicit QA administration permissions via
 * {@link com.devpulse.backend.workspace.service.WorkspaceAuthorizationService}.
 * A workspace {@code MEMBER} or {@code MAINTAINER} can never obtain QA admin rights
 * through {@code qa_role}.
 */
public enum QaRole {
    NONE,
    QA,
    QA_LEAD,
    DEVELOPER,
    PROJECT_MANAGER
}
