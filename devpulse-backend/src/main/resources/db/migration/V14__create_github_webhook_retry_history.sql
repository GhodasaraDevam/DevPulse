-- DevPulse Phase 16.12D: Auditable manual webhook retry history and last_failed_at timestamp

ALTER TABLE github_webhook_deliveries
    ADD COLUMN last_failed_at TIMESTAMPTZ;

CREATE TABLE github_webhook_retry_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id UUID NOT NULL,
    requested_by_user_id UUID NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    previous_status VARCHAR(20) NOT NULL,
    previous_attempts INTEGER NOT NULL,
    previous_last_error VARCHAR(2000),
    outcome VARCHAR(20) NOT NULL DEFAULT 'QUEUED',
    completed_at TIMESTAMPTZ,
    outcome_error VARCHAR(2000),
    CONSTRAINT fk_gh_retry_history_delivery FOREIGN KEY (delivery_id)
        REFERENCES github_webhook_deliveries (id) ON DELETE CASCADE,
    CONSTRAINT fk_gh_retry_history_user FOREIGN KEY (requested_by_user_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_gh_retry_history_outcome CHECK (outcome IN ('QUEUED', 'PROCESSED', 'FAILED')),
    CONSTRAINT chk_gh_retry_history_prev_attempts CHECK (previous_attempts >= 0)
);

CREATE INDEX idx_gh_retry_history_delivery_id ON github_webhook_retry_history (delivery_id, requested_at DESC);
CREATE INDEX idx_gh_retry_history_queued ON github_webhook_retry_history (delivery_id) WHERE outcome = 'QUEUED';
