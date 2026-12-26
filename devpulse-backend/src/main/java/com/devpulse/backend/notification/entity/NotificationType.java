package com.devpulse.backend.notification.entity;

/**
 * Supported persistent user notification categories.
 */
public enum NotificationType {
    ISSUE_ASSIGNED,
    ISSUE_COMMENTED,
    SPRINT_STARTED,
    SPRINT_COMPLETED,
    DEFECT_ASSIGNED,
    DEFECT_QA_ASSIGNED,
    DEFECT_REVIEW_REQUESTED,
    DEFECT_RESOLVED,
    DEFECT_REOPENED,
    DEFECT_VERIFIED,
    DEFECT_CLOSED,
    DEFECT_COMMENTED
}
