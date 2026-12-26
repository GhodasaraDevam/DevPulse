-- DevPulse QA Defect Management Phase 1: Defect comments, evidence attachments, immutable audit history,
-- and extended notification type check constraint.

CREATE TABLE defect_comments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    defect_id UUID NOT NULL,
    author_id UUID,
    author_name_snapshot VARCHAR(150) NOT NULL,
    content TEXT NOT NULL,
    is_internal BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_defect_comments_defect FOREIGN KEY (defect_id)
        REFERENCES defects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defect_comments_author FOREIGN KEY (author_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_defect_comments_content_not_blank CHECK (LENGTH(TRIM(content)) > 0),
    CONSTRAINT chk_defect_comments_author_snapshot_not_blank CHECK (LENGTH(TRIM(author_name_snapshot)) > 0)
);

CREATE INDEX idx_defect_comments_defect_created
    ON defect_comments (defect_id, created_at ASC);
CREATE INDEX idx_defect_comments_author_id
    ON defect_comments (author_id);

CREATE TABLE defect_attachments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    defect_id UUID NOT NULL,
    uploaded_by UUID,
    uploaded_by_name_snapshot VARCHAR(150) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    storage_key VARCHAR(512) NOT NULL,
    content_type VARCHAR(150) NOT NULL,
    file_size BIGINT NOT NULL,
    checksum_sha256 VARCHAR(64) NOT NULL,
    evidence_category VARCHAR(30) NOT NULL DEFAULT 'REPRO_EVIDENCE',
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    deleted_at TIMESTAMPTZ,
    deleted_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_defect_attachments_defect FOREIGN KEY (defect_id)
        REFERENCES defects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defect_attachments_uploaded_by FOREIGN KEY (uploaded_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defect_attachments_deleted_by FOREIGN KEY (deleted_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT uq_defect_attachments_storage_key UNIQUE (storage_key),
    CONSTRAINT chk_defect_attachments_uploader_snapshot_not_blank CHECK (LENGTH(TRIM(uploaded_by_name_snapshot)) > 0),
    CONSTRAINT chk_defect_attachments_filename_not_blank CHECK (LENGTH(TRIM(original_filename)) > 0),
    CONSTRAINT chk_defect_attachments_storage_key_not_blank CHECK (LENGTH(TRIM(storage_key)) > 0),
    CONSTRAINT chk_defect_attachments_content_type_not_blank CHECK (LENGTH(TRIM(content_type)) > 0),
    CONSTRAINT chk_defect_attachments_file_size CHECK (file_size > 0 AND file_size <= 10485760),
    CONSTRAINT chk_defect_attachments_checksum_sha256 CHECK (checksum_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_defect_attachments_evidence_category CHECK (
        evidence_category IN ('REPRO_EVIDENCE', 'FIX_EVIDENCE', 'VERIFICATION_EVIDENCE', 'LOG_FILE', 'OTHER')
    ),
    CONSTRAINT chk_defect_attachments_status CHECK (status IN ('ACTIVE', 'PENDING_DELETION'))
);

CREATE INDEX idx_defect_attachments_defect_status
    ON defect_attachments (defect_id, status, created_at DESC);
CREATE INDEX idx_defect_attachments_uploaded_by
    ON defect_attachments (uploaded_by);

CREATE TABLE defect_activities (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    defect_id UUID NOT NULL,
    actor_id UUID,
    actor_name_snapshot VARCHAR(150) NOT NULL,
    actor_role_snapshot VARCHAR(30) NOT NULL,
    activity_type VARCHAR(50) NOT NULL,
    field_name VARCHAR(60),
    previous_value JSONB,
    new_value JSONB,
    reason TEXT,
    description TEXT NOT NULL,
    metadata JSONB,
    request_id VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_defect_activities_defect FOREIGN KEY (defect_id)
        REFERENCES defects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defect_activities_actor FOREIGN KEY (actor_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_defect_activities_actor_snapshot_not_blank CHECK (LENGTH(TRIM(actor_name_snapshot)) > 0),
    CONSTRAINT chk_defect_activities_actor_role_not_blank CHECK (LENGTH(TRIM(actor_role_snapshot)) > 0),
    CONSTRAINT chk_defect_activities_description_not_blank CHECK (LENGTH(TRIM(description)) > 0),
    CONSTRAINT chk_defect_activities_type CHECK (activity_type IN (
        'DEFECT_CREATED',
        'DEFECT_UPDATED',
        'STATUS_CHANGED',
        'SEVERITY_CHANGED',
        'PRIORITY_CHANGED',
        'ASSIGNEE_CHANGED',
        'QA_OWNER_CHANGED',
        'DUE_DATE_CHANGED',
        'REVIEW_REQUESTED',
        'REVIEW_CONFIRMED',
        'REVIEW_REJECTED',
        'DEFECT_RESOLVED',
        'DEFECT_VERIFIED',
        'DEFECT_CLOSED',
        'DEFECT_REOPENED',
        'DEFECT_LINKED',
        'DEFECT_UNLINKED',
        'LINKED_ISSUE_CHANGED',
        'LABEL_ADDED',
        'LABEL_REMOVED',
        'COMMENT_ADDED',
        'COMMENT_UPDATED',
        'COMMENT_DELETED',
        'ATTACHMENT_ADDED',
        'ATTACHMENT_DELETED',
        'DEFECT_ARCHIVED',
        'DEFECT_RESTORED'
    ))
);

CREATE INDEX idx_defect_activities_defect_created
    ON defect_activities (defect_id, created_at DESC, id DESC);
CREATE INDEX idx_defect_activities_actor_id
    ON defect_activities (actor_id);
CREATE INDEX idx_defect_activities_activity_type
    ON defect_activities (activity_type);
CREATE INDEX idx_defect_activities_field_name
    ON defect_activities (field_name)
    WHERE field_name IS NOT NULL;

CREATE OR REPLACE FUNCTION prevent_defect_activity_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'defect_activities is append-only and cannot be modified or deleted'
        USING ERRCODE = '23514';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_prevent_defect_activity_mutation
    BEFORE UPDATE OR DELETE ON defect_activities
    FOR EACH ROW
    EXECUTE FUNCTION prevent_defect_activity_mutation();

ALTER TABLE notifications
    DROP CONSTRAINT chk_notifications_type;

ALTER TABLE notifications
    ADD CONSTRAINT chk_notifications_type CHECK (notification_type IN (
        'ISSUE_ASSIGNED',
        'ISSUE_COMMENTED',
        'SPRINT_STARTED',
        'SPRINT_COMPLETED',
        'DEFECT_ASSIGNED',
        'DEFECT_QA_ASSIGNED',
        'DEFECT_REVIEW_REQUESTED',
        'DEFECT_RESOLVED',
        'DEFECT_REOPENED',
        'DEFECT_VERIFIED',
        'DEFECT_CLOSED',
        'DEFECT_COMMENTED'
    ));
