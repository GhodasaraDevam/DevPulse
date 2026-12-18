-- DevPulse Phase 16.12D2: Enforce at most one QUEUED manual retry audit record per webhook delivery

DROP INDEX IF EXISTS idx_gh_retry_history_queued;

CREATE UNIQUE INDEX uq_gh_retry_history_queued
    ON github_webhook_retry_history (delivery_id)
    WHERE outcome = 'QUEUED';
