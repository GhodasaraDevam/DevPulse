-- DevPulse Phase 16.22: Per-aggregate monotonic outbox sequencing

CREATE TABLE outbox_aggregate_sequences (
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id UUID NOT NULL,
    last_sequence BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (aggregate_type, aggregate_id),
    CONSTRAINT chk_outbox_agg_seq_positive CHECK (last_sequence >= 0),
    CONSTRAINT chk_outbox_agg_seq_type_not_blank CHECK (LENGTH(TRIM(aggregate_type)) > 0)
);

ALTER TABLE outbox_events
    ADD COLUMN aggregate_sequence BIGINT;

ALTER TABLE outbox_events
    ADD CONSTRAINT chk_outbox_events_aggregate_sequence
        CHECK (aggregate_sequence IS NULL OR aggregate_sequence >= 1);

CREATE UNIQUE INDEX uq_outbox_events_aggregate_sequence
    ON outbox_events (aggregate_type, aggregate_id, aggregate_sequence)
    WHERE aggregate_sequence IS NOT NULL;
