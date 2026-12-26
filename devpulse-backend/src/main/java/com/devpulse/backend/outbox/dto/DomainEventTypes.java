package com.devpulse.backend.outbox.dto;

/**
 * Canonical aggregate types and domain event type constants for the transactional outbox.
 */
public final class DomainEventTypes {

    private DomainEventTypes() {
    }

    // Aggregate types
    public static final String AGGREGATE_WORKSPACE = "workspace";
    public static final String AGGREGATE_PROJECT = "project";
    public static final String AGGREGATE_ISSUE = "issue";
    public static final String AGGREGATE_SPRINT = "sprint";
    public static final String AGGREGATE_ISSUE_COMMENT = "issue_comment";
    public static final String AGGREGATE_ISSUE_ATTACHMENT = "issue_attachment";
    public static final String AGGREGATE_GITHUB_REPOSITORY = "github_repository";
    public static final String AGGREGATE_DEFECT = "defect";
    public static final String AGGREGATE_DEFECT_COMMENT = "defect_comment";
    public static final String AGGREGATE_DEFECT_ATTACHMENT = "defect_attachment";

    // Workspace events
    public static final String WORKSPACE_CREATED = "WORKSPACE_CREATED";
    public static final String WORKSPACE_UPDATED = "WORKSPACE_UPDATED";
    public static final String WORKSPACE_DELETED = "WORKSPACE_DELETED";

    // Project events
    public static final String PROJECT_CREATED = "PROJECT_CREATED";
    public static final String PROJECT_UPDATED = "PROJECT_UPDATED";
    public static final String PROJECT_STATUS_CHANGED = "PROJECT_STATUS_CHANGED";
    public static final String PROJECT_DELETED = "PROJECT_DELETED";

    // Issue events
    public static final String ISSUE_CREATED = "ISSUE_CREATED";
    public static final String ISSUE_UPDATED = "ISSUE_UPDATED";
    public static final String ISSUE_STATUS_CHANGED = "ISSUE_STATUS_CHANGED";
    public static final String ISSUE_PRIORITY_CHANGED = "ISSUE_PRIORITY_CHANGED";
    public static final String ISSUE_ASSIGNEE_CHANGED = "ISSUE_ASSIGNEE_CHANGED";
    public static final String ISSUE_DELETED = "ISSUE_DELETED";

    // Sprint events
    public static final String SPRINT_CREATED = "SPRINT_CREATED";
    public static final String SPRINT_STARTED = "SPRINT_STARTED";
    public static final String SPRINT_COMPLETED = "SPRINT_COMPLETED";
    public static final String SPRINT_UPDATED = "SPRINT_UPDATED";
    public static final String SPRINT_DELETED = "SPRINT_DELETED";
    public static final String SPRINT_ISSUE_ASSIGNED = "SPRINT_ISSUE_ASSIGNED";
    public static final String SPRINT_ISSUE_REMOVED = "SPRINT_ISSUE_REMOVED";

    // Comment events
    public static final String ISSUE_COMMENT_CREATED = "ISSUE_COMMENT_CREATED";
    public static final String ISSUE_COMMENT_UPDATED = "ISSUE_COMMENT_UPDATED";
    public static final String ISSUE_COMMENT_DELETED = "ISSUE_COMMENT_DELETED";

    // Attachment events
    public static final String ISSUE_ATTACHMENT_ADDED = "ISSUE_ATTACHMENT_ADDED";
    public static final String ISSUE_ATTACHMENT_DELETED = "ISSUE_ATTACHMENT_DELETED";

    // GitHub integration events
    public static final String AGGREGATE_GITHUB_INSTALLATION = "github_installation";
    public static final String GITHUB_REPOSITORY_CONNECTED = "GITHUB_REPOSITORY_CONNECTED";
    public static final String GITHUB_REPOSITORY_DISCONNECTED = "GITHUB_REPOSITORY_DISCONNECTED";
    public static final String GITHUB_ISSUE_REFERENCED = "GITHUB_ISSUE_REFERENCED";
    public static final String GITHUB_APP_INSTALLATION_SUSPENDED = "GITHUB_APP_INSTALLATION_SUSPENDED";
    public static final String GITHUB_APP_INSTALLATION_REACTIVATED = "GITHUB_APP_INSTALLATION_REACTIVATED";
    public static final String GITHUB_APP_INSTALLATION_DELETED = "GITHUB_APP_INSTALLATION_DELETED";
    public static final String GITHUB_APP_REPOSITORY_ACCESS_REVOKED = "GITHUB_APP_REPOSITORY_ACCESS_REVOKED";
    public static final String GITHUB_APP_REPOSITORY_RESTORED = "GITHUB_APP_REPOSITORY_RESTORED";

    // QA Defect events
    public static final String DEFECT_CREATED = "DEFECT_CREATED";
    public static final String DEFECT_UPDATED = "DEFECT_UPDATED";
    public static final String DEFECT_STATUS_CHANGED = "DEFECT_STATUS_CHANGED";
    public static final String DEFECT_ASSIGNEE_CHANGED = "DEFECT_ASSIGNEE_CHANGED";
    public static final String DEFECT_QA_OWNER_CHANGED = "DEFECT_QA_OWNER_CHANGED";
    public static final String DEFECT_DUPLICATED = "DEFECT_DUPLICATED";
    public static final String DEFECT_ARCHIVED = "DEFECT_ARCHIVED";
    public static final String DEFECT_RESTORED = "DEFECT_RESTORED";
    public static final String DEFECT_COMMENT_CREATED = "DEFECT_COMMENT_CREATED";
    public static final String DEFECT_ATTACHMENT_ADDED = "DEFECT_ATTACHMENT_ADDED";
    public static final String DEFECT_ATTACHMENT_DELETED = "DEFECT_ATTACHMENT_DELETED";
}
