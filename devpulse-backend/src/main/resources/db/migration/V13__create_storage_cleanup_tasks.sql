-- DevPulse Phase 16.4D: Durable Asynchronous MinIO Attachment Cleanup Queue

CREATE TABLE storage_cleanup_tasks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL,
    project_id UUID NOT NULL,
    storage_key VARCHAR(512) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    locked_at TIMESTAMPTZ,
    locked_by VARCHAR(100),
    claim_token UUID,
    last_error VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    CONSTRAINT uq_storage_cleanup_tasks_storage_key UNIQUE (storage_key),
    CONSTRAINT chk_storage_cleanup_tasks_status CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
    CONSTRAINT chk_storage_cleanup_tasks_attempts CHECK (attempts >= 0),
    CONSTRAINT chk_storage_cleanup_tasks_storage_key_not_blank CHECK (LENGTH(TRIM(storage_key)) > 0)
);

CREATE INDEX idx_storage_cleanup_tasks_pending_eligible
    ON storage_cleanup_tasks (next_attempt_at, created_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_storage_cleanup_tasks_processing_locked
    ON storage_cleanup_tasks (locked_at)
    WHERE status = 'PROCESSING';

CREATE INDEX idx_storage_cleanup_tasks_project_id
    ON storage_cleanup_tasks (project_id);
