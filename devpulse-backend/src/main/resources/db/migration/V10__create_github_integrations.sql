-- DevPulse Phase 14: GitHub Repository Connections, Webhook Deliveries, and Issue References

CREATE TABLE github_repositories (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id UUID NOT NULL,
    github_repository_id BIGINT NOT NULL,
    owner_login VARCHAR(255) NOT NULL,
    repository_name VARCHAR(255) NOT NULL,
    full_name VARCHAR(512) NOT NULL,
    html_url VARCHAR(1000) NOT NULL,
    default_branch VARCHAR(255),
    installation_id BIGINT,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_github_repositories_project FOREIGN KEY (project_id)
        REFERENCES projects (id) ON DELETE CASCADE,
    CONSTRAINT uq_github_repositories_project UNIQUE (project_id),
    CONSTRAINT uq_github_repositories_github_id UNIQUE (github_repository_id),
    CONSTRAINT chk_github_repositories_owner_not_blank CHECK (LENGTH(TRIM(owner_login)) > 0),
    CONSTRAINT chk_github_repositories_name_not_blank CHECK (LENGTH(TRIM(repository_name)) > 0),
    CONSTRAINT chk_github_repositories_full_name_not_blank CHECK (LENGTH(TRIM(full_name)) > 0),
    CONSTRAINT chk_github_repositories_url_not_blank CHECK (LENGTH(TRIM(html_url)) > 0)
);

CREATE INDEX idx_github_repositories_project_id ON github_repositories (project_id);

CREATE TABLE github_webhook_deliveries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    github_delivery_id VARCHAR(255) NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    repository_id BIGINT,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'RECEIVED',
    attempts INTEGER NOT NULL DEFAULT 0,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMPTZ,
    last_error VARCHAR(2000),
    CONSTRAINT uq_github_webhook_deliveries_delivery_id UNIQUE (github_delivery_id),
    CONSTRAINT chk_github_webhook_deliveries_status CHECK (status IN ('RECEIVED', 'PROCESSING', 'PROCESSED', 'FAILED')),
    CONSTRAINT chk_github_webhook_deliveries_attempts CHECK (attempts >= 0)
);

CREATE INDEX idx_github_webhook_deliveries_repo_id ON github_webhook_deliveries (repository_id);
CREATE INDEX idx_github_webhook_deliveries_status ON github_webhook_deliveries (status);

CREATE TABLE github_issue_references (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    issue_id UUID NOT NULL,
    github_repository_id BIGINT NOT NULL,
    reference_type VARCHAR(20) NOT NULL,
    external_id VARCHAR(100) NOT NULL,
    title VARCHAR(500),
    url VARCHAR(1000) NOT NULL,
    author_login VARCHAR(255),
    state VARCHAR(50),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_github_issue_refs_issue FOREIGN KEY (issue_id)
        REFERENCES issues (id) ON DELETE CASCADE,
    CONSTRAINT uq_github_issue_refs_unique UNIQUE (issue_id, reference_type, external_id),
    CONSTRAINT chk_github_issue_refs_type CHECK (reference_type IN ('COMMIT', 'PULL_REQUEST'))
);

CREATE INDEX idx_github_issue_refs_issue_id ON github_issue_references (issue_id);
CREATE INDEX idx_github_issue_refs_repo_id ON github_issue_references (github_repository_id);

ALTER TABLE issue_activities
    DROP CONSTRAINT chk_issue_activities_type;

ALTER TABLE issue_activities
    ADD CONSTRAINT chk_issue_activities_type CHECK (activity_type IN (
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
        'SPRINT_REMOVED',
        'ATTACHMENT_ADDED',
        'ATTACHMENT_DELETED',
        'GITHUB_COMMIT_LINKED',
        'GITHUB_PR_LINKED',
        'GITHUB_PR_UPDATED',
        'GITHUB_PR_MERGED'
    ));
