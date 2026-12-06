-- DevPulse Phase 6: Issue and Task Management (projects counter, issues, issue_labels, issue_label_assignments)

ALTER TABLE projects
    ADD COLUMN next_issue_number BIGINT NOT NULL DEFAULT 1;

CREATE TABLE issues (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id UUID NOT NULL,
    issue_key VARCHAR(40) NOT NULL,
    title VARCHAR(200) NOT NULL,
    description TEXT,
    issue_type VARCHAR(20) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'BACKLOG',
    priority VARCHAR(20) NOT NULL,
    reporter_id UUID NOT NULL,
    assignee_id UUID,
    due_date DATE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_issues_project FOREIGN KEY (project_id)
        REFERENCES projects (id) ON DELETE CASCADE,
    CONSTRAINT fk_issues_reporter FOREIGN KEY (reporter_id)
        REFERENCES users (id) ON DELETE RESTRICT,
    CONSTRAINT fk_issues_assignee FOREIGN KEY (assignee_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT uq_issues_project_issue_key UNIQUE (project_id, issue_key),
    CONSTRAINT chk_issues_type CHECK (issue_type IN ('BUG', 'FEATURE', 'TASK')),
    CONSTRAINT chk_issues_status CHECK (status IN ('BACKLOG', 'TODO', 'IN_PROGRESS', 'IN_REVIEW', 'DONE', 'CANCELLED')),
    CONSTRAINT chk_issues_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL'))
);

CREATE INDEX idx_issues_project_id ON issues (project_id);
CREATE INDEX idx_issues_assignee_id ON issues (assignee_id);
CREATE INDEX idx_issues_reporter_id ON issues (reporter_id);
CREATE INDEX idx_issues_status ON issues (status);
CREATE INDEX idx_issues_priority ON issues (priority);
CREATE INDEX idx_issues_created_at ON issues (created_at);

CREATE TABLE issue_labels (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL,
    name VARCHAR(50) NOT NULL,
    color VARCHAR(7),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_issue_labels_workspace FOREIGN KEY (workspace_id)
        REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT chk_issue_labels_color CHECK (color IS NULL OR color ~ '^#[0-9A-Fa-f]{6}$')
);

CREATE UNIQUE INDEX uq_issue_labels_workspace_name_lower
    ON issue_labels (workspace_id, LOWER(name));
CREATE INDEX idx_issue_labels_workspace_id ON issue_labels (workspace_id);

CREATE TABLE issue_label_assignments (
    issue_id UUID NOT NULL,
    label_id UUID NOT NULL,
    CONSTRAINT pk_issue_label_assignments PRIMARY KEY (issue_id, label_id),
    CONSTRAINT fk_issue_label_assignments_issue FOREIGN KEY (issue_id)
        REFERENCES issues (id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_label_assignments_label FOREIGN KEY (label_id)
        REFERENCES issue_labels (id) ON DELETE CASCADE
);

CREATE INDEX idx_issue_label_assignments_label_id ON issue_label_assignments (label_id);

CREATE OR REPLACE FUNCTION enforce_issue_label_same_workspace()
RETURNS TRIGGER AS $$
DECLARE
    issue_ws_id UUID;
    label_ws_id UUID;
BEGIN
    SELECT p.workspace_id INTO issue_ws_id
    FROM issues i
    JOIN projects p ON p.id = i.project_id
    WHERE i.id = NEW.issue_id;

    SELECT l.workspace_id INTO label_ws_id
    FROM issue_labels l
    WHERE l.id = NEW.label_id;

    IF issue_ws_id IS NULL OR label_ws_id IS NULL OR issue_ws_id <> label_ws_id THEN
        RAISE EXCEPTION 'Issue and label must belong to the same workspace'
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_issue_label_same_workspace
    BEFORE INSERT OR UPDATE ON issue_label_assignments
    FOR EACH ROW
    EXECUTE FUNCTION enforce_issue_label_same_workspace();
