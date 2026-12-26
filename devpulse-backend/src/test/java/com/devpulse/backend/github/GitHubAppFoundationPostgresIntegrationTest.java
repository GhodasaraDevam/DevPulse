package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devpulse.backend.github.entity.GitHubAppInstallState;
import com.devpulse.backend.github.entity.GitHubConnectionMode;
import com.devpulse.backend.github.entity.GitHubInstallation;
import com.devpulse.backend.github.entity.GitHubInstallationStatus;
import com.devpulse.backend.github.entity.GitHubReferenceType;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.GitHubWebhookRetryHistory;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.repository.GitHubAppInstallStateRepository;
import com.devpulse.backend.github.repository.GitHubInstallationRepository;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.repository.GitHubWebhookRetryHistoryRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_POSTGRES_URL:jdbc:postgresql://localhost:5434/devpulse_isolated_test}",
        "spring.datasource.username=${TEST_POSTGRES_USER:test_user}",
        "spring.datasource.password=${TEST_POSTGRES_PASSWORD:test_pass}",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.auth.jwt.secret=isolated-test-jwt-secret-key-min-32-bytes-long",
        "app.github.webhook-secret=isolated-test-github-webhook-secret",
        "app.storage.endpoint=${TEST_MINIO_ENDPOINT:http://localhost:19000}",
        "app.storage.access-key=${TEST_MINIO_ACCESS_KEY:isolated-access}",
        "app.storage.secret-key=${TEST_MINIO_SECRET_KEY:isolated-secret}",
        "app.outbox.enabled=false",
        "app.github.worker-enabled=false",
        "app.storage.cleanup.enabled=false",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.websocket.allowed-origins=http://localhost:5173",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
class GitHubAppFoundationPostgresIntegrationTest {

    @MockitoBean
    private S3Client s3Client;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private GitHubInstallationRepository installationRepository;

    @Autowired
    private GitHubAppInstallStateRepository installStateRepository;

    @Autowired
    private GitHubRepositoryConnectionRepository connectionRepository;

    @Autowired
    private GitHubWebhookDeliveryRepository deliveryRepository;

    @Autowired
    private GitHubWebhookRetryHistoryRepository retryHistoryRepository;

    @Autowired
    private GitHubIssueReferenceRepository issueReferenceRepository;

    private TransactionTemplate txTemplate;
    private User user;
    private Workspace workspaceA;
    private Workspace workspaceB;
    private Project projectA;
    private Project projectB;

    @BeforeEach
    void setUp() {
        txTemplate = new TransactionTemplate(transactionManager);
        jdbcTemplate.execute("""
                TRUNCATE TABLE
                    github_app_install_states,
                    github_webhook_retry_history,
                    github_webhook_deliveries,
                    github_issue_references,
                    github_repositories,
                    github_installations,
                    outbox_events,
                    issue_activities,
                    issues,
                    projects,
                    workspace_members,
                    workspaces,
                    users
                CASCADE
                """);

        user = userRepository.saveAndFlush(new User("App Admin", "app.admin@devpulse.local", "hashed-pw"));
        workspaceA = workspaceRepository.saveAndFlush(new Workspace("WS A", "ws-a", null, user));
        workspaceB = workspaceRepository.saveAndFlush(new Workspace("WS B", "ws-b", null, user));
        projectA = projectRepository.saveAndFlush(
                new Project(workspaceA, "Proj A", "PRA", null, ProjectStatus.ACTIVE, user)
        );
        projectB = projectRepository.saveAndFlush(
                new Project(workspaceB, "Proj B", "PRB", null, ProjectStatus.ACTIVE, user)
        );
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.execute("""
                TRUNCATE TABLE
                    github_app_install_states,
                    github_webhook_retry_history,
                    github_webhook_deliveries,
                    github_issue_references,
                    github_repositories,
                    github_installations,
                    outbox_events,
                    issue_activities,
                    issues,
                    projects,
                    workspace_members,
                    workspaces,
                    users
                CASCADE
                """);
    }

    @Test
    void flywayV16AppliedAndExistingV10ToV15ConstraintsRemainIntact() {
        List<String> versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = TRUE ORDER BY installed_rank",
                String.class
        );
        assertThat(versions).contains("10", "11", "12", "13", "14", "15", "16", "17");

        List<String> tables = jdbcTemplate.queryForList("""
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN (
                      'github_repositories',
                      'github_webhook_deliveries',
                      'github_issue_references',
                      'github_webhook_retry_history',
                      'github_installations',
                      'github_app_install_states'
                  )
                """, String.class);
        assertThat(tables).containsExactlyInAnyOrder(
                "github_repositories",
                "github_webhook_deliveries",
                "github_issue_references",
                "github_webhook_retry_history",
                "github_installations",
                "github_app_install_states"
        );

        String queuedIndex = jdbcTemplate.queryForObject("""
                SELECT indexname
                FROM pg_indexes
                WHERE schemaname = 'public'
                  AND tablename = 'github_webhook_retry_history'
                  AND indexname = 'uq_gh_retry_history_queued'
                """, String.class);
        assertThat(queuedIndex).isEqualTo("uq_gh_retry_history_queued");
    }

    @Test
    void manualConnectionsDefaultToManualAndSupportOptionalUnverifiedInstallationId() {
        GitHubRepositoryConnection manual = connectionRepository.saveAndFlush(new GitHubRepositoryConnection(
                projectA,
                111222L,
                "devpulse-org",
                "manual-repo",
                "devpulse-org/manual-repo",
                "https://github.com/devpulse-org/manual-repo",
                "main",
                999000L
        ));

        GitHubRepositoryConnection reloaded = connectionRepository.findById(manual.getId()).orElseThrow();
        assertThat(reloaded.getConnectionMode()).isEqualTo(GitHubConnectionMode.MANUAL);
        assertThat(reloaded.getAppInstallation()).isNull();
        assertThat(reloaded.getInstallationId()).isEqualTo(999000L);

        // Unsupported connection_mode value is rejected by DB CHECK constraint
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                "UPDATE github_repositories SET connection_mode = 'OAUTH' WHERE id = ?",
                manual.getId()
        ))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void installationCannotBeDuplicatedAcrossWorkspacesAndAppConnectionEnforcesConsistency() {
        GitHubInstallation instA = installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceA,
                555123L,
                "devpulse-org",
                "ORGANIZATION",
                GitHubInstallationStatus.ACTIVE,
                user
        ));

        assertThatThrownBy(() -> installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceB,
                555123L,
                "devpulse-org",
                "ORGANIZATION",
                GitHubInstallationStatus.ACTIVE,
                user
        ))).isInstanceOf(DataIntegrityViolationException.class);

        // GITHUB_APP mode without app_installation_id violates CHECK constraint
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> jdbcTemplate.update("""
                INSERT INTO github_repositories
                    (project_id, github_repository_id, owner_login, repository_name, full_name, html_url, connection_mode)
                VALUES (?, 222333, 'devpulse-org', 'bad-app', 'devpulse-org/bad-app', 'https://github.com/devpulse-org/bad-app', 'GITHUB_APP')
                """, projectA.getId())))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Valid GITHUB_APP connection links to github_installations via UUID FK and matching installation_id
        GitHubRepositoryConnection appConn = new GitHubRepositoryConnection(
                projectA,
                222333L,
                "devpulse-org",
                "app-repo",
                "devpulse-org/app-repo",
                "https://github.com/devpulse-org/app-repo",
                "main",
                instA.getGithubInstallationId()
        );
        appConn.setConnectionMode(GitHubConnectionMode.GITHUB_APP);
        appConn.setAppInstallation(instA);
        connectionRepository.saveAndFlush(appConn);

        // Deleting referenced installation is restricted while GITHUB_APP repository references it
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status ->
                jdbcTemplate.update("DELETE FROM github_installations WHERE id = ?", instA.getId())
        )).isInstanceOf(DataIntegrityViolationException.class);

        // V17: ACTIVE or SUSPENDED installation blocks a second non-DELETED installation on the same workspace
        assertThatThrownBy(() -> installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceA,
                555124L,
                "devpulse-org-2",
                "ORGANIZATION",
                GitHubInstallationStatus.ACTIVE,
                user
        ))).isInstanceOf(DataIntegrityViolationException.class);

        txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                "UPDATE github_installations SET status = 'SUSPENDED' WHERE id = ?",
                instA.getId()
        ));
        assertThatThrownBy(() -> installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceA,
                555125L,
                "devpulse-org-3",
                "ORGANIZATION",
                GitHubInstallationStatus.ACTIVE,
                user
        ))).isInstanceOf(DataIntegrityViolationException.class);

        // Marking the previous installation DELETED allows a replacement installation on the same workspace
        txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                "UPDATE github_installations SET status = 'DELETED' WHERE id = ?",
                instA.getId()
        ));
        GitHubInstallation replacement = installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceA,
                555126L,
                "devpulse-org-new",
                "ORGANIZATION",
                GitHubInstallationStatus.ACTIVE,
                user
        ));
        assertThat(replacement.getId()).isNotNull();
    }

    @Test
    void installStateEnforcesUniqueHashWorkspaceProjectConsistencyAndSingleUseConsumption() {
        String hash1 = "a".repeat(64);
        installStateRepository.saveAndFlush(new GitHubAppInstallState(
                hash1,
                workspaceA,
                projectA,
                user,
                Instant.now().plusSeconds(600)
        ));

        // Duplicate state_hash is rejected
        assertThatThrownBy(() -> installStateRepository.saveAndFlush(new GitHubAppInstallState(
                hash1,
                workspaceA,
                projectA,
                user,
                Instant.now().plusSeconds(600)
        ))).isInstanceOf(DataIntegrityViolationException.class);

        // Cross-workspace project_id is rejected by composite FK (workspace_id, project_id)
        String hashCross = "b".repeat(64);
        assertThatThrownBy(() -> installStateRepository.saveAndFlush(new GitHubAppInstallState(
                hashCross,
                workspaceA,
                projectB,
                user,
                Instant.now().plusSeconds(600)
        ))).isInstanceOf(DataIntegrityViolationException.class);

        // Single-use atomic consumption succeeds once and fails on replay
        int firstConsume = txTemplate.execute(status -> installStateRepository.consumeValidState(
                hash1, workspaceA.getId(), projectA.getId(), user.getId(), Instant.now()
        ));
        int secondConsume = txTemplate.execute(status -> installStateRepository.consumeValidState(
                hash1, workspaceA.getId(), projectA.getId(), user.getId(), Instant.now()
        ));
        assertThat(firstConsume).isEqualTo(1);
        assertThat(secondConsume).isZero();
    }

    @Test
    void existingWebhookDeliveryRetryHistoryAndIssueReferencesRemainUnaffected() {
        Issue issue = issueRepository.saveAndFlush(new Issue(
                projectA,
                "PRA-1",
                "Existing webhook issue",
                null,
                IssueType.TASK,
                IssueStatus.TODO,
                IssuePriority.MEDIUM,
                user,
                null,
                null
        ));

        GitHubWebhookDelivery delivery = new GitHubWebhookDelivery(
                "deliv-e1-check",
                "push",
                333444L,
                Map.of("ref", "refs/heads/main")
        );
        delivery.setStatus(WebhookDeliveryStatus.FAILED);
        delivery.setAttempts(5);
        delivery.setLastError("Transient failure");
        delivery.setLastFailedAt(Instant.now());
        delivery = deliveryRepository.saveAndFlush(delivery);

        GitHubWebhookRetryHistory history = retryHistoryRepository.saveAndFlush(new GitHubWebhookRetryHistory(
                delivery,
                user,
                WebhookDeliveryStatus.FAILED,
                5,
                "Transient failure"
        ));

        int insertedRef = txTemplate.execute(status -> issueReferenceRepository.insertIfAbsent(
                issue.getId(),
                333444L,
                GitHubReferenceType.COMMIT.name(),
                "abc1234",
                "PRA-1 commit",
                "https://github.com/devpulse-org/manual-repo/commit/abc1234",
                "octocat",
                "committed",
                null
        ));

        assertThat(history.getId()).isNotNull();
        assertThat(insertedRef).isEqualTo(1);
        assertThat(issueReferenceRepository.findByIssueIdOrderByCreatedAtDesc(issue.getId())).hasSize(1);
    }
}
