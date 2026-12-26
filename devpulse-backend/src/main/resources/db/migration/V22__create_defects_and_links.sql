-- DevPulse QA Defect Management Phase 1: Core defects, defect links, and label assignments
-- Archival-first design: defects, projects, workspaces, and canonical duplicates use ON DELETE RESTRICT
-- to preserve immutable defect audit history. Optional linked_issue_id uses ON DELETE SET NULL so
-- deleting an issue never deletes a defect.

ALTER TABLE projects
    ADD COLUMN next_defect_number BIGINT NOT NULL DEFAULT 1;

ALTER TABLE projects
    ADD CONSTRAINT chk_projects_next_defect_number
        CHECK (next_defect_number >= 1);

CREATE TABLE defects (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL,
    project_id UUID NOT NULL,
    defect_key VARCHAR(45) NOT NULL,
    title VARCHAR(250) NOT NULL,
    description TEXT,
    module VARCHAR(120),
    environment VARCHAR(30),
    environment_details VARCHAR(255),
    found_in_build VARCHAR(100) NOT NULL,
    fixed_in_build VARCHAR(100),
    steps_to_reproduce TEXT NOT NULL,
    expected_result TEXT NOT NULL,
    actual_result TEXT NOT NULL,
    severity VARCHAR(20) NOT NULL,
    priority VARCHAR(20) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'NEW',
    resolution_type VARCHAR(30),
    proposed_resolution_type VARCHAR(30),
    resolution_notes TEXT,
    reopen_reason TEXT,
    reopen_count INTEGER NOT NULL DEFAULT 0,
    reporter_id UUID,
    reporter_name_snapshot VARCHAR(150) NOT NULL,
    assignee_id UUID,
    qa_owner_id UUID,
    last_resolved_by UUID,
    last_resolved_by_name_snapshot VARCHAR(150),
    proposed_resolution_by UUID,
    verified_by UUID,
    verified_by_name_snapshot VARCHAR(150),
    closed_by UUID,
    closed_by_name_snapshot VARCHAR(150),
    duplicate_of_defect_id UUID,
    linked_issue_id UUID,
    due_date DATE,
    is_archived BOOLEAN NOT NULL DEFAULT FALSE,
    archived_at TIMESTAMPTZ,
    archived_by UUID,
    archived_by_name_snapshot VARCHAR(150),
    archive_reason TEXT,
    triaged_at TIMESTAMPTZ,
    started_at TIMESTAMPTZ,
    review_requested_at TIMESTAMPTZ,
    resolved_at TIMESTAMPTZ,
    verified_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,
    reopened_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_defects_workspace FOREIGN KEY (workspace_id)
        REFERENCES workspaces (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defects_project FOREIGN KEY (project_id)
        REFERENCES projects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defects_reporter FOREIGN KEY (reporter_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_assignee FOREIGN KEY (assignee_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_qa_owner FOREIGN KEY (qa_owner_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_last_resolved_by FOREIGN KEY (last_resolved_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_proposed_resolution_by FOREIGN KEY (proposed_resolution_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_verified_by FOREIGN KEY (verified_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_closed_by FOREIGN KEY (closed_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_archived_by FOREIGN KEY (archived_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_defects_duplicate_of FOREIGN KEY (duplicate_of_defect_id)
        REFERENCES defects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defects_linked_issue FOREIGN KEY (linked_issue_id)
        REFERENCES issues (id) ON DELETE SET NULL,
    CONSTRAINT uq_defects_project_defect_key UNIQUE (project_id, defect_key),
    CONSTRAINT chk_defects_title_len CHECK (LENGTH(TRIM(title)) >= 3),
    CONSTRAINT chk_defects_defect_key_not_blank CHECK (LENGTH(TRIM(defect_key)) > 0),
    CONSTRAINT chk_defects_found_in_build_not_blank CHECK (LENGTH(TRIM(found_in_build)) > 0),
    CONSTRAINT chk_defects_steps_not_blank CHECK (LENGTH(TRIM(steps_to_reproduce)) > 0),
    CONSTRAINT chk_defects_expected_not_blank CHECK (LENGTH(TRIM(expected_result)) > 0),
    CONSTRAINT chk_defects_actual_not_blank CHECK (LENGTH(TRIM(actual_result)) > 0),
    CONSTRAINT chk_defects_reporter_snapshot_not_blank CHECK (LENGTH(TRIM(reporter_name_snapshot)) > 0),
    CONSTRAINT chk_defects_environment CHECK (
        environment IS NULL OR environment IN ('DEV', 'QA', 'STAGING', 'UAT', 'PROD')
    ),
    CONSTRAINT chk_defects_severity CHECK (
        severity IN ('BLOCKER', 'CRITICAL', 'MAJOR', 'MINOR', 'TRIVIAL')
    ),
    CONSTRAINT chk_defects_priority CHECK (
        priority IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW')
    ),
    CONSTRAINT chk_defects_status CHECK (status IN (
        'NEW',
        'TRIAGED',
        'IN_PROGRESS',
        'PENDING_QA_REVIEW',
        'RESOLVED',
        'VERIFIED',
        'CLOSED',
        'REOPENED',
        'NOT_A_BUG',
        'DUPLICATE',
        'DEFERRED',
        'CANNOT_REPRODUCE'
    )),
    CONSTRAINT chk_defects_resolution_type CHECK (
        resolution_type IS NULL OR resolution_type IN (
            'FIXED', 'NOT_A_BUG', 'DUPLICATE', 'DEFERRED', 'CANNOT_REPRODUCE'
        )
    ),
    CONSTRAINT chk_defects_proposed_resolution_type CHECK (
        proposed_resolution_type IS NULL OR proposed_resolution_type IN ('NOT_A_BUG', 'CANNOT_REPRODUCE')
    ),
    CONSTRAINT chk_defects_pending_review_proposal CHECK (
        (status = 'PENDING_QA_REVIEW' AND proposed_resolution_type IS NOT NULL)
        OR status <> 'PENDING_QA_REVIEW'
    ),
    CONSTRAINT chk_defects_reopen_count_non_negative CHECK (reopen_count >= 0),
    CONSTRAINT chk_defects_version_non_negative CHECK (version >= 0),
    CONSTRAINT chk_defects_no_self_duplicate CHECK (
        duplicate_of_defect_id IS NULL OR duplicate_of_defect_id <> id
    ),
    CONSTRAINT chk_defects_archive_consistency CHECK (
        (is_archived = FALSE AND archived_at IS NULL)
        OR (is_archived = TRUE AND archived_at IS NOT NULL)
    )
);

CREATE INDEX idx_defects_ws_archived_status_severity
    ON defects (workspace_id, is_archived, status, severity);
CREATE INDEX idx_defects_ws_proj_archived_status
    ON defects (workspace_id, project_id, is_archived, status);
CREATE INDEX idx_defects_ws_assignee_status
    ON defects (workspace_id, assignee_id, status);
CREATE INDEX idx_defects_ws_qa_owner_status
    ON defects (workspace_id, qa_owner_id, status);
CREATE INDEX idx_defects_ws_created_at
    ON defects (workspace_id, created_at DESC);
CREATE INDEX idx_defects_ws_environment
    ON defects (workspace_id, environment);
CREATE INDEX idx_defects_ws_module
    ON defects (workspace_id, module);
CREATE INDEX idx_defects_duplicate_of
    ON defects (duplicate_of_defect_id)
    WHERE duplicate_of_defect_id IS NOT NULL;
CREATE INDEX idx_defects_linked_issue
    ON defects (linked_issue_id)
    WHERE linked_issue_id IS NOT NULL;

CREATE TABLE defect_links (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source_defect_id UUID NOT NULL,
    target_defect_id UUID NOT NULL,
    link_type VARCHAR(30) NOT NULL,
    created_by UUID,
    created_by_name_snapshot VARCHAR(150) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_defect_links_source FOREIGN KEY (source_defect_id)
        REFERENCES defects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defect_links_target FOREIGN KEY (target_defect_id)
        REFERENCES defects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defect_links_created_by FOREIGN KEY (created_by)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT uq_defect_links_unique UNIQUE (source_defect_id, target_defect_id, link_type),
    CONSTRAINT chk_defect_links_no_self CHECK (source_defect_id <> target_defect_id),
    CONSTRAINT chk_defect_links_type CHECK (
        link_type IN ('DUPLICATE_OF', 'REGRESSION_OF', 'RELATED_TO', 'BLOCKS')
    ),
    CONSTRAINT chk_defect_links_creator_snapshot_not_blank CHECK (
        LENGTH(TRIM(created_by_name_snapshot)) > 0
    )
);

CREATE INDEX idx_defect_links_source ON defect_links (source_defect_id);
CREATE INDEX idx_defect_links_target ON defect_links (target_defect_id);

CREATE TABLE defect_label_assignments (
    defect_id UUID NOT NULL,
    label_id UUID NOT NULL,
    CONSTRAINT pk_defect_label_assignments PRIMARY KEY (defect_id, label_id),
    CONSTRAINT fk_defect_label_assignments_defect FOREIGN KEY (defect_id)
        REFERENCES defects (id) ON DELETE RESTRICT,
    CONSTRAINT fk_defect_label_assignments_label FOREIGN KEY (label_id)
        REFERENCES issue_labels (id) ON DELETE CASCADE
);

CREATE INDEX idx_defect_label_assignments_label_id ON defect_label_assignments (label_id);

CREATE OR REPLACE FUNCTION enforce_defect_label_same_workspace()
RETURNS TRIGGER AS $$
DECLARE
    defect_ws_id UUID;
    label_ws_id UUID;
BEGIN
    SELECT d.workspace_id INTO defect_ws_id
    FROM defects d
    WHERE d.id = NEW.defect_id;

    SELECT l.workspace_id INTO label_ws_id
    FROM issue_labels l
    WHERE l.id = NEW.label_id;

    IF defect_ws_id IS NULL OR label_ws_id IS NULL OR defect_ws_id <> label_ws_id THEN
        RAISE EXCEPTION 'Defect and label must belong to the same workspace'
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_defect_label_same_workspace
    BEFORE INSERT OR UPDATE ON defect_label_assignments
    FOR EACH ROW
    EXECUTE FUNCTION enforce_defect_label_same_workspace();
