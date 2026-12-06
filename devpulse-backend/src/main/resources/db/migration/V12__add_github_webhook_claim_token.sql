-- DevPulse Phase 14 Concurrency Fix: Per-claim ownership token for webhook deliveries

ALTER TABLE github_webhook_deliveries
    ADD COLUMN claim_token UUID;
