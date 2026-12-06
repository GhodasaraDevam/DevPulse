-- DevPulse Phase 7: Sprint Management (sprints, sprint_issues, partial unique index, same-project trigger)

CREATE TABLE sprints (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id UUID NOT NULL,
    name VARCHAR(150) NOT NULL,
    goal TEXT,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PLANNED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_sprints_project FOREIGN KEY (project_id)
        REFERENCES projects (id) ON DELETE CASCADE,
    CONSTRAINT chk_sprints_date_range CHECK (end_date >= start_date),
    CONSTRAINT chk_sprints_status CHECK (status IN ('PLANNED', 'ACTIVE', 'COMPLETED'))
);

CREATE INDEX idx_sprints_project_id ON sprints (project_id);
CREATE INDEX idx_sprints_status ON sprints (status);
CREATE INDEX idx_sprints_start_date ON sprints (start_date);
CREATE INDEX idx_sprints_end_date ON sprints (end_date);

CREATE UNIQUE INDEX uq_sprints_one_active_per_project
    ON sprints (project_id)
    WHERE status = 'ACTIVE';

CREATE TABLE sprint_issues (
    sprint_id UUID NOT NULL,
    issue_id UUID NOT NULL,
    added_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_sprint_issues PRIMARY KEY (sprint_id, issue_id),
    CONSTRAINT fk_sprint_issues_sprint FOREIGN KEY (sprint_id)
        REFERENCES sprints (id) ON DELETE CASCADE,
    CONSTRAINT fk_sprint_issues_issue FOREIGN KEY (issue_id)
        REFERENCES issues (id) ON DELETE CASCADE,
    CONSTRAINT uq_sprint_issues_issue_id UNIQUE (issue_id)
);

CREATE OR REPLACE FUNCTION enforce_sprint_issue_same_project()
RETURNS TRIGGER AS $$
DECLARE
    sprint_proj_id UUID;
    issue_proj_id UUID;
BEGIN
    SELECT s.project_id INTO sprint_proj_id
    FROM sprints s
    WHERE s.id = NEW.sprint_id;

    SELECT i.project_id INTO issue_proj_id
    FROM issues i
    WHERE i.id = NEW.issue_id;

    IF sprint_proj_id IS NULL OR issue_proj_id IS NULL OR sprint_proj_id <> issue_proj_id THEN
        RAISE EXCEPTION 'Sprint and issue must belong to the same project'
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_sprint_issue_same_project
    BEFORE INSERT OR UPDATE ON sprint_issues
    FOR EACH ROW
    EXECUTE FUNCTION enforce_sprint_issue_same_project();
