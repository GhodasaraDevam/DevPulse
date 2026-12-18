-- DevPulse Phase 16.19: Partial indexes for storage cleanup observability, health, and retention queries

CREATE INDEX idx_storage_cleanup_tasks_failed_created
    ON storage_cleanup_tasks (created_at)
    WHERE status = 'FAILED';

CREATE INDEX idx_storage_cleanup_tasks_completed_at
    ON storage_cleanup_tasks (completed_at)
    WHERE status = 'COMPLETED';

CREATE INDEX idx_storage_cleanup_tasks_pending_created
    ON storage_cleanup_tasks (created_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_issue_attachments_pending_deletion_created
    ON issue_attachments (created_at)
    WHERE status = 'PENDING_DELETION';
