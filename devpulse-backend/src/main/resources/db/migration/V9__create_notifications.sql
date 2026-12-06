-- DevPulse Phase 13: Persistent User Notifications

CREATE TABLE notifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recipient_id UUID NOT NULL,
    workspace_id UUID,
    event_id UUID NOT NULL,
    notification_type VARCHAR(100) NOT NULL,
    title VARCHAR(200) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    resource_type VARCHAR(50),
    resource_id UUID,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    read_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_notifications_recipient FOREIGN KEY (recipient_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_notifications_workspace FOREIGN KEY (workspace_id)
        REFERENCES workspaces (id) ON DELETE SET NULL,
    CONSTRAINT uq_notifications_recipient_event UNIQUE (recipient_id, event_id),
    CONSTRAINT chk_notifications_read_consistency CHECK (
        (is_read = FALSE AND read_at IS NULL) OR (is_read = TRUE AND read_at IS NOT NULL)
    ),
    CONSTRAINT chk_notifications_title_not_blank CHECK (LENGTH(TRIM(title)) > 0),
    CONSTRAINT chk_notifications_message_not_blank CHECK (LENGTH(TRIM(message)) > 0),
    CONSTRAINT chk_notifications_type CHECK (notification_type IN (
        'ISSUE_ASSIGNED',
        'ISSUE_COMMENTED',
        'SPRINT_STARTED',
        'SPRINT_COMPLETED'
    ))
);

CREATE INDEX idx_notifications_recipient_created
    ON notifications (recipient_id, created_at DESC, id DESC);

CREATE INDEX idx_notifications_recipient_unread
    ON notifications (recipient_id)
    WHERE is_read = FALSE;

CREATE INDEX idx_notifications_workspace_created
    ON notifications (workspace_id, created_at DESC);
