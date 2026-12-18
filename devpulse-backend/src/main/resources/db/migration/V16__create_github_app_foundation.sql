-- DevPulse Phase 16.12E1: GitHub App installations, install state tracking, and repository connection_mode

CREATE TABLE github_installations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace_id UUID NOT NULL,
    github_installation_id BIGINT NOT NULL,
    account_login VARCHAR(255) NOT NULL,
    account_type VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    installed_by_user_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_github_installations_workspace FOREIGN KEY (workspace_id)
        REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_github_installations_installed_by FOREIGN KEY (installed_by_user_id)
        REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT uq_github_installations_github_id UNIQUE (github_installation_id),
    CONSTRAINT uq_github_installations_id_external UNIQUE (id, github_installation_id),
    CONSTRAINT chk_github_installations_account_login CHECK (LENGTH(TRIM(account_login)) > 0),
    CONSTRAINT chk_github_installations_account_type CHECK (LENGTH(TRIM(account_type)) > 0),
    CONSTRAINT chk_github_installations_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETED')),
    CONSTRAINT chk_github_installations_external_id CHECK (github_installation_id > 0)
);

CREATE INDEX idx_github_installations_workspace_id ON github_installations (workspace_id);

ALTER TABLE projects
    ADD CONSTRAINT uq_projects_workspace_id UNIQUE (workspace_id, id);

CREATE TABLE github_app_install_states (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    state_hash VARCHAR(64) NOT NULL,
    workspace_id UUID NOT NULL,
    project_id UUID NOT NULL,
    user_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_github_app_install_states_hash UNIQUE (state_hash),
    CONSTRAINT fk_gh_install_states_workspace_project FOREIGN KEY (workspace_id, project_id)
        REFERENCES projects (workspace_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_gh_install_states_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT chk_gh_install_states_hash_len CHECK (LENGTH(TRIM(state_hash)) = 64)
);

CREATE INDEX idx_gh_install_states_expires_at ON github_app_install_states (expires_at);
CREATE INDEX idx_gh_install_states_unused_hash ON github_app_install_states (state_hash) WHERE used_at IS NULL;

ALTER TABLE github_repositories
    ADD COLUMN connection_mode VARCHAR(20) NOT NULL DEFAULT 'MANUAL',
    ADD COLUMN app_installation_id UUID,
    ADD CONSTRAINT chk_github_repositories_connection_mode CHECK (connection_mode IN ('MANUAL', 'GITHUB_APP')),
    ADD CONSTRAINT fk_github_repositories_app_installation FOREIGN KEY (app_installation_id, installation_id)
        REFERENCES github_installations (id, github_installation_id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_github_repositories_mode_consistency CHECK (
        (connection_mode = 'MANUAL' AND app_installation_id IS NULL)
        OR (connection_mode = 'GITHUB_APP' AND app_installation_id IS NOT NULL AND installation_id IS NOT NULL)
    );

CREATE INDEX idx_github_repositories_app_installation_id ON github_repositories (app_installation_id);
