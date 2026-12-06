-- DevPulse Phase 9: Issue Comments and Append-Only Activity History

CREATE TABLE issue_comments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issue_id UUID NOT NULL,
    author_id UUID NOT NULL,
    content TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_issue_comments_issue FOREIGN KEY (issue_id)
        REFERENCES issues (id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_comments_author FOREIGN KEY (author_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT chk_issue_comments_content_not_blank CHECK (LENGTH(TRIM(content)) > 0)
);

CREATE INDEX idx_issue_comments_issue_id ON issue_comments (issue_id);
CREATE INDEX idx_issue_comments_author_id ON issue_comments (author_id);
CREATE INDEX idx_issue_comments_created_at ON issue_comments (created_at);

CREATE TABLE issue_activities (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issue_id UUID NOT NULL,
    actor_id UUID,
    actor_name_snapshot VARCHAR(150),
    activity_type VARCHAR(40) NOT NULL,
    description TEXT NOT NULL,
    metadata JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_issue_activities_issue FOREIGN KEY (issue_id)
        REFERENCES issues (id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_activities_actor FOREIGN KEY (actor_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT chk_issue_activities_type CHECK (activity_type IN (
        'ISSUE_CREATED',
        'ISSUE_UPDATED',
        'STATUS_CHANGED',
        'PRIORITY_CHANGED',
        'ASSIGNEE_CHANGED',
        'DUE_DATE_CHANGED',
        'LABEL_ADDED',
        'LABEL_REMOVED',
        'COMMENT_ADDED',
        'COMMENT_UPDATED',
        'COMMENT_DELETED',
        'SPRINT_ASSIGNED',
        'SPRINT_REMOVED'
    ))
);

CREATE INDEX idx_issue_activities_issue_id ON issue_activities (issue_id);
CREATE INDEX idx_issue_activities_actor_id ON issue_activities (actor_id);
CREATE INDEX idx_issue_activities_activity_type ON issue_activities (activity_type);
CREATE INDEX idx_issue_activities_created_at ON issue_activities (created_at);
