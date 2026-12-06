-- DevPulse Phase 10: Issue File Attachments and Activity Types

CREATE TABLE issue_attachments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issue_id UUID NOT NULL,
    uploaded_by UUID NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    storage_key VARCHAR(512) NOT NULL,
    content_type VARCHAR(150) NOT NULL,
    file_size BIGINT NOT NULL,
    checksum_sha256 VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_issue_attachments_issue FOREIGN KEY (issue_id)
        REFERENCES issues (id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_attachments_uploaded_by FOREIGN KEY (uploaded_by)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT uq_issue_attachments_storage_key UNIQUE (storage_key),
    CONSTRAINT chk_issue_attachments_filename_not_blank CHECK (LENGTH(TRIM(original_filename)) > 0),
    CONSTRAINT chk_issue_attachments_storage_key_not_blank CHECK (LENGTH(TRIM(storage_key)) > 0),
    CONSTRAINT chk_issue_attachments_content_type_not_blank CHECK (LENGTH(TRIM(content_type)) > 0),
    CONSTRAINT chk_issue_attachments_file_size CHECK (file_size > 0 AND file_size <= 10485760),
    CONSTRAINT chk_issue_attachments_checksum_sha256 CHECK (checksum_sha256 ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_issue_attachments_issue_id ON issue_attachments (issue_id);
CREATE INDEX idx_issue_attachments_uploaded_by ON issue_attachments (uploaded_by);
CREATE INDEX idx_issue_attachments_created_at ON issue_attachments (created_at);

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
        'ATTACHMENT_DELETED'
    ));
