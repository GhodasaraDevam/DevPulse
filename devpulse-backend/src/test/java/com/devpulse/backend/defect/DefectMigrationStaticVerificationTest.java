package com.devpulse.backend.defect;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Static contract verification for Phase 1 Flyway migrations V21–V23.
 */
class DefectMigrationStaticVerificationTest {

    private static final Path MIGRATION_DIR = Path.of("src/main/resources/db/migration");

    @Test
    void v21DefaultsQaRoleToNoneAndExcludesAdmin() throws IOException {
        String sql = Files.readString(MIGRATION_DIR.resolve("V21__add_workspace_qa_role.sql"), StandardCharsets.UTF_8);

        assertThat(sql).contains("ADD COLUMN qa_role VARCHAR(25) NOT NULL DEFAULT 'NONE'");
        assertThat(sql).contains("CHECK (qa_role IN ('NONE', 'QA', 'QA_LEAD', 'DEVELOPER', 'PROJECT_MANAGER'))");
        assertThat(sql).doesNotContain("UPDATE workspace_members");
        assertThat(sql).doesNotContain("'ADMIN'");
    }

    @Test
    void v22EnforcesArchivalRestrictConstraintsAndOptionalIssueLink() throws IOException {
        String sql = Files.readString(MIGRATION_DIR.resolve("V22__create_defects_and_links.sql"), StandardCharsets.UTF_8);

        assertThat(sql).contains("REFERENCES workspaces (id) ON DELETE RESTRICT");
        assertThat(sql).contains("REFERENCES projects (id) ON DELETE RESTRICT");
        assertThat(sql).contains("REFERENCES defects (id) ON DELETE RESTRICT");
        assertThat(sql).contains("REFERENCES issues (id) ON DELETE SET NULL");
        assertThat(sql).contains("'BLOCKER', 'CRITICAL', 'MAJOR', 'MINOR', 'TRIVIAL'");
        assertThat(sql).contains("'CRITICAL', 'HIGH', 'MEDIUM', 'LOW'");
        assertThat(sql).contains("'PENDING_QA_REVIEW'");
        assertThat(sql).contains("chk_defects_no_self_duplicate");
        assertThat(sql).contains("chk_defects_pending_review_proposal");
        assertThat(sql).contains("trg_enforce_defect_label_same_workspace");
    }

    @Test
    void v23EnforcesImmutableAuditHistoryWithoutCascadeConflict() throws IOException {
        String sql = Files.readString(
                MIGRATION_DIR.resolve("V23__create_defect_comments_attachments_activities.sql"),
                StandardCharsets.UTF_8
        );

        assertThat(sql).doesNotContain("REFERENCES defects (id) ON DELETE CASCADE");
        assertThat(sql).contains("REFERENCES defects (id) ON DELETE RESTRICT");
        assertThat(sql).contains("trg_prevent_defect_activity_mutation");
        assertThat(sql).contains("BEFORE UPDATE OR DELETE ON defect_activities");
        assertThat(sql).contains("ERRCODE = '23514'");
        assertThat(sql).contains("'DEFECT_REVIEW_REQUESTED'");
        assertThat(sql).contains("'DEFECT_CLOSED'");
    }
}
