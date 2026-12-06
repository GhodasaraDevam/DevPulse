-- DevPulse Phase 14 Remediation: Durable webhook worker fields, PR head_sha tracking, and PR activity types

ALTER TABLE github_webhook_deliveries
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN locked_at TIMESTAMPTZ,
    ADD COLUMN locked_by VARCHAR(100);

CREATE INDEX idx_github_webhook_deliveries_received_eligible
    ON github_webhook_deliveries (next_attempt_at, received_at)
    WHERE status = 'RECEIVED';

CREATE INDEX idx_github_webhook_deliveries_processing_locked
    ON github_webhook_deliveries (locked_at)
    WHERE status = 'PROCESSING';

ALTER TABLE github_issue_references
    ADD COLUMN head_sha VARCHAR(64);

ALTER TABLE issue_activities
    DROP CONSTRAINT chk_issue_activities_type;

ALTER TABLE issue_activities
    ADD CONSTRAINT chk_issue_activities_type CHECK (activity_type IN (
        'ISSUE_CREATED',
        'ISSUE_UPDATED',
        'STATUS_CHANGED',
        'PRIORITY_CHANGED',
        'ASSIGNEE_CHANGED',
        'DUE_DATE_CHANGED',
        'LABEL_ADDED',
        'LABEL_REMOVED',
        'COMMENT_ADDED',
        'COMMENT_UPDATED',
        'COMMENT_DELETED',
        'SPRINT_ASSIGNED',
        'SPRINT_REMOVED',
        'ATTACHMENT_ADDED',
        'ATTACHMENT_DELETED',
        'GITHUB_COMMIT_LINKED',
        'GITHUB_PULL_REQUEST_OPENED',
        'GITHUB_PULL_REQUEST_UPDATED',
        'GITHUB_PULL_REQUEST_MERGED'
    ));
