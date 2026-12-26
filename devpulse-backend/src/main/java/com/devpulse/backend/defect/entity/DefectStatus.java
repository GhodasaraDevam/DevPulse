package com.devpulse.backend.defect.entity;

/**
 * Workflow status of a QA defect.
 *
 * <p>Direct {@code RESOLVED -> CLOSED} is forbidden by the defect lifecycle policy.
 * Developer-proposed {@code NOT_A_BUG} and {@code CANNOT_REPRODUCE} dispositions enter
 * {@link #PENDING_QA_REVIEW} until independently confirmed or rejected by QA.
 */
public enum DefectStatus {
    NEW,
    TRIAGED,
    IN_PROGRESS,
    PENDING_QA_REVIEW,
    RESOLVED,
    VERIFIED,
    CLOSED,
    REOPENED,
    NOT_A_BUG,
    DUPLICATE,
    DEFERRED,
    CANNOT_REPRODUCE
}
