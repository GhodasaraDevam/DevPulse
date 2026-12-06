-- DevPulse Phase 10 Audit: Add recoverable deletion state to issue_attachments

ALTER TABLE issue_attachments
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE';

ALTER TABLE issue_attachments
    ADD CONSTRAINT chk_issue_attachments_status
        CHECK (status IN ('ACTIVE', 'PENDING_DELETION'));

CREATE INDEX idx_issue_attachments_status ON issue_attachments (status);
