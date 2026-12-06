-- DevPulse Phase 11: Transactional Outbox Events Table

CREATE TABLE outbox_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(150) NOT NULL,
    event_version INTEGER NOT NULL DEFAULT 1,
    payload JSONB NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error VARCHAR(2000),
    locked_at TIMESTAMPTZ,
    locked_by VARCHAR(100),
    CONSTRAINT chk_outbox_events_status CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED')),
    CONSTRAINT chk_outbox_events_version CHECK (event_version >= 1),
    CONSTRAINT chk_outbox_events_attempts CHECK (attempts >= 0),
    CONSTRAINT chk_outbox_events_aggregate_type_not_blank CHECK (LENGTH(TRIM(aggregate_type)) > 0),
    CONSTRAINT chk_outbox_events_event_type_not_blank CHECK (LENGTH(TRIM(event_type)) > 0)
);

CREATE INDEX idx_outbox_events_pending_eligible
    ON outbox_events (next_attempt_at, created_at)
    WHERE status = 'PENDING';

CREATE INDEX idx_outbox_events_processing_locked
    ON outbox_events (locked_at)
    WHERE status = 'PROCESSING';

CREATE INDEX idx_outbox_events_aggregate
    ON outbox_events (aggregate_type, aggregate_id);

CREATE INDEX idx_outbox_events_type_occurred
    ON outbox_events (event_type, occurred_at);
