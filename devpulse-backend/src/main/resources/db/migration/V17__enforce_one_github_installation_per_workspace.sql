-- DevPulse Phase 16.12E3B: Enforce at most one non-DELETED GitHub App installation per workspace

CREATE UNIQUE INDEX uq_github_installations_workspace_non_deleted
    ON github_installations (workspace_id)
    WHERE status <> 'DELETED';
