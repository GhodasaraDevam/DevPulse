-- DevPulse Phase 17.2: PostgreSQL-backed fixed-window rate limit buckets for multi-replica coordination

CREATE TABLE rate_limit_buckets (
    bucket_key VARCHAR(200) NOT NULL,
    window_start TIMESTAMPTZ NOT NULL,
    request_count INTEGER NOT NULL DEFAULT 1,
    PRIMARY KEY (bucket_key, window_start),
    CONSTRAINT chk_rate_limit_count_positive CHECK (request_count >= 1)
);

CREATE INDEX idx_rate_limit_buckets_window_start
    ON rate_limit_buckets (window_start);
