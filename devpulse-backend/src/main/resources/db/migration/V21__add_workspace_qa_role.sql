-- DevPulse QA Defect Management Phase 1: Separate explicit QA role on workspace_members
-- Existing workspace roles (ADMIN, MAINTAINER, MEMBER) remain completely unchanged.
-- ADMIN is intentionally excluded from qa_role: only workspace role ADMIN grants QA admin rights
-- implicitly via WorkspaceAuthorizationService.effectiveQaRole(...).
-- All existing members default to 'NONE' (no automatic role escalation).

ALTER TABLE workspace_members
    ADD COLUMN qa_role VARCHAR(25) NOT NULL DEFAULT 'NONE';

ALTER TABLE workspace_members
    ADD CONSTRAINT chk_workspace_members_qa_role
        CHECK (qa_role IN ('NONE', 'QA', 'QA_LEAD', 'DEVELOPER', 'PROJECT_MANAGER'));

CREATE INDEX idx_workspace_members_workspace_qa_role
    ON workspace_members (workspace_id, qa_role);
