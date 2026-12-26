package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.entity.GitHubConnectionMode;
import com.devpulse.backend.github.entity.GitHubInstallation;
import com.devpulse.backend.github.entity.GitHubInstallationStatus;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.repository.GitHubInstallationRepository;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.service.GitHubWebhookService;
import com.devpulse.backend.github.service.GitHubWebhookWorker;
import com.devpulse.backend.issue.activity.repository.IssueActivityRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_POSTGRES_URL:jdbc:postgresql://localhost:5434/devpulse_isolated_test}",
        "spring.datasource.username=${TEST_POSTGRES_USER:test_user}",
        "spring.datasource.password=${TEST_POSTGRES_PASSWORD:test_pass}",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.auth.jwt.secret=isolated-test-jwt-secret-key-min-32-bytes-long",
        "app.github.webhook-secret=isolated-test-github-webhook-secret",
        "app.github.app.enabled=true",
        "app.github.app.app-id=123456",
        "app.github.app.app-slug=devpulse-test-app",
        "app.github.app.private-key-pem=SYNTHETIC-TEST-PEM",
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
class GitHubAppLifecycleWebhookPostgresIntegrationTest {

    @MockitoBean
    private S3Client s3Client;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private GitHubProperties gitHubProperties;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceMemberRepository workspaceMemberRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private GitHubInstallationRepository installationRepository;

    @Autowired
    private GitHubRepositoryConnectionRepository connectionRepository;

    @Autowired
    private GitHubWebhookDeliveryRepository deliveryRepository;

    @Autowired
    private GitHubIssueReferenceRepository referenceRepository;

    @Autowired
    private IssueActivityRepository activityRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private GitHubWebhookWorker webhookWorker;

    @Autowired
    private GitHubWebhookService webhookService;

    private MockMvc mockMvc;
    private TransactionTemplate txTemplate;
    private User adminUser;
    private Workspace workspaceA;
    private Workspace workspaceB;
    private Project projectA;
    private Project projectB;
    private Issue issueA;
    private GitHubInstallation installationA;
    private GitHubRepositoryConnection appConnectionA;
    private GitHubRepositoryConnection manualConnectionB;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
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

        adminUser = userRepository.saveAndFlush(new User("Lifecycle Admin", "lc.admin@devpulse.local", "pw"));
        workspaceA = workspaceRepository.saveAndFlush(new Workspace("WS A", "ws-a", null, adminUser));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspaceA, adminUser, WorkspaceRole.ADMIN));
        projectA = projectRepository.saveAndFlush(
                new Project(workspaceA, "Proj A", "PRA", null, ProjectStatus.ACTIVE, adminUser)
        );
        issueA = issueRepository.saveAndFlush(new Issue(
                projectA, "PRA-1", "Lifecycle issue", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, adminUser, null, null
        ));

        workspaceB = workspaceRepository.saveAndFlush(new Workspace("WS B", "ws-b", null, adminUser));
        projectB = projectRepository.saveAndFlush(
                new Project(workspaceB, "Proj B", "PRB", null, ProjectStatus.ACTIVE, adminUser)
        );

        installationA = installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceA, 500001L, "devpulse-org", "Organization", GitHubInstallationStatus.ACTIVE, adminUser
        ));

        appConnectionA = new GitHubRepositoryConnection(
                projectA, 600001L, "devpulse-org", "app-repo", "devpulse-org/app-repo",
                "https://github.com/devpulse-org/app-repo", "main", 500001L
        );
        appConnectionA.setConnectionMode(GitHubConnectionMode.GITHUB_APP);
        appConnectionA.setAppInstallation(installationA);
        appConnectionA = connectionRepository.saveAndFlush(appConnectionA);

        manualConnectionB = connectionRepository.saveAndFlush(new GitHubRepositoryConnection(
                projectB, 600002L, "manual-org", "manual-repo", "manual-org/manual-repo",
                "https://github.com/manual-org/manual-repo", "main", 500001L
        ));
    }

    @AfterEach
    void tearDown() {
        txTemplate.executeWithoutResult(status -> {
            jdbcTemplate.update(
                    "DELETE FROM github_webhook_retry_history WHERE delivery_id IN (SELECT id FROM github_webhook_deliveries WHERE github_delivery_id LIKE 'lc-%')"
            );
            jdbcTemplate.update("DELETE FROM github_webhook_deliveries WHERE github_delivery_id LIKE 'lc-%'");
            if (issueA != null) {
                jdbcTemplate.update("DELETE FROM github_issue_references WHERE issue_id = ?", issueA.getId());
                jdbcTemplate.update("DELETE FROM issue_activities WHERE issue_id = ?", issueA.getId());
            }
            if (appConnectionA != null) {
                jdbcTemplate.update("DELETE FROM outbox_events WHERE aggregate_id = ?", appConnectionA.getId());
            }
            if (installationA != null) {
                jdbcTemplate.update("DELETE FROM outbox_events WHERE aggregate_id = ?", installationA.getId());
            }
            if (issueA != null) {
                jdbcTemplate.update("DELETE FROM outbox_events WHERE aggregate_id = ?", issueA.getId());
            }
            if (projectA != null) {
                jdbcTemplate.update("DELETE FROM github_repositories WHERE project_id = ?", projectA.getId());
                jdbcTemplate.update("DELETE FROM issues WHERE project_id = ?", projectA.getId());
            }
            if (projectB != null) {
                jdbcTemplate.update("DELETE FROM github_repositories WHERE project_id = ?", projectB.getId());
                jdbcTemplate.update("DELETE FROM issues WHERE project_id = ?", projectB.getId());
            }
            if (workspaceA != null) {
                jdbcTemplate.update("DELETE FROM github_installations WHERE workspace_id = ?", workspaceA.getId());
                jdbcTemplate.update("DELETE FROM projects WHERE workspace_id = ?", workspaceA.getId());
                jdbcTemplate.update("DELETE FROM workspace_members WHERE workspace_id = ?", workspaceA.getId());
                jdbcTemplate.update("DELETE FROM workspaces WHERE id = ?", workspaceA.getId());
            }
            if (workspaceB != null) {
                jdbcTemplate.update("DELETE FROM github_installations WHERE workspace_id = ?", workspaceB.getId());
                jdbcTemplate.update("DELETE FROM projects WHERE workspace_id = ?", workspaceB.getId());
                jdbcTemplate.update("DELETE FROM workspace_members WHERE workspace_id = ?", workspaceB.getId());
                jdbcTemplate.update("DELETE FROM workspaces WHERE id = ?", workspaceB.getId());
            }
            if (adminUser != null) {
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", adminUser.getId());
            }
        });
    }

    @Test
    void installationSuspendUnsuspendDeleteAndUnknownInstallationLifecycle() throws Exception {
        // Invalid signature rejected
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "lc-bad-sig")
                        .header("X-GitHub-Event", "installation")
                        .header("X-Hub-Signature-256", "sha256=0000000000000000000000000000000000000000000000000000000000000000")
                        .content("{\"action\":\"suspend\",\"installation\":{\"id\":500001}}"))
                .andExpect(status().isUnauthorized());

        // Unknown installation ID is safely acknowledged without creating orphan installations
        deliverAndProcess("lc-unknown-1", "installation", "{\"action\":\"created\",\"installation\":{\"id\":999888}}");
        assertThat(installationRepository.findByGithubInstallationId(999888L)).isEmpty();

        // installation.suspend -> SUSPENDED, push ignored while suspended
        deliverAndProcess("lc-suspend-1", "installation", "{\"action\":\"suspend\",\"installation\":{\"id\":500001}}");
        assertThat(installationRepository.findById(installationA.getId()).orElseThrow().getStatus())
                .isEqualTo(GitHubInstallationStatus.SUSPENDED);
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_APP_INSTALLATION_SUSPENDED))
                .hasSize(1);

        deliverAndProcess("lc-push-while-suspended", "push", pushPayload(600001L, 500001L, "sha-susp", "PRA-1 ignored"));
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueA.getId())).isEmpty();

        // installation.unsuspend -> ACTIVE, push now links commit
        deliverAndProcess("lc-unsuspend-1", "installation", "{\"action\":\"unsuspend\",\"installation\":{\"id\":500001}}");
        assertThat(installationRepository.findById(installationA.getId()).orElseThrow().getStatus())
                .isEqualTo(GitHubInstallationStatus.ACTIVE);
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_APP_INSTALLATION_REACTIVATED))
                .hasSize(1);

        // Duplicate delivery ID is ignored idempotently
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "lc-unsuspend-1")
                        .header("X-GitHub-Event", "installation")
                        .header("X-Hub-Signature-256", sign("{\"action\":\"unsuspend\",\"installation\":{\"id\":500001}}"))
                        .content("{\"action\":\"unsuspend\",\"installation\":{\"id\":500001}}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("DUPLICATE_ACCEPTED"));
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_APP_INSTALLATION_REACTIVATED))
                .hasSize(1);

        // Mismatched installation.id in push payload is ignored
        deliverAndProcess("lc-push-mismatch-inst", "push", pushPayload(600001L, 777777L, "sha-mismatch", "PRA-1 mismatch"));
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueA.getId())).isEmpty();

        // Valid push succeeds
        deliverAndProcess("lc-push-valid", "push", pushPayload(600001L, 500001L, "sha-ok-1", "PRA-1 valid"));
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueA.getId())).hasSize(1);

        // installation.deleted -> DELETED + deactivates GITHUB_APP connections, preserves MANUAL connection & history
        deliverAndProcess("lc-delete-1", "installation", "{\"action\":\"deleted\",\"installation\":{\"id\":500001}}");
        assertThat(installationRepository.findById(installationA.getId()).orElseThrow().getStatus())
                .isEqualTo(GitHubInstallationStatus.DELETED);
        assertThat(connectionRepository.findById(appConnectionA.getId()).orElseThrow().isActive()).isFalse();
        assertThat(connectionRepository.findById(manualConnectionB.getId()).orElseThrow().isActive()).isTrue();
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueA.getId())).hasSize(1);
        assertThat(activityRepository.count()).isEqualTo(1L);
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_APP_INSTALLATION_DELETED))
                .hasSize(1);

        // Stale created/unsuspend cannot resurrect a DELETED installation
        deliverAndProcess("lc-stale-created", "installation", "{\"action\":\"created\",\"installation\":{\"id\":500001}}");
        deliverAndProcess("lc-stale-unsuspend", "installation", "{\"action\":\"unsuspend\",\"installation\":{\"id\":500001}}");
        assertThat(installationRepository.findById(installationA.getId()).orElseThrow().getStatus())
                .isEqualTo(GitHubInstallationStatus.DELETED);
    }

    @Test
    void installationRepositoriesAddedAndRemovedPreserveHistoryAndManualConnections() throws Exception {
        // Seed existing issue reference and activity before removal
        deliverAndProcess("lc-repo-seed-push", "push", pushPayload(600001L, 500001L, "sha-seed", "PRA-1 before removal"));
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueA.getId())).hasSize(1);

        // installation_repositories.removed affects only appConnectionA (600001), not manualConnectionB (600002)
        String removedPayload = """
                {
                  "action": "removed",
                  "installation": { "id": 500001 },
                  "repositories_removed": [
                    { "id": 600001, "full_name": "devpulse-org/app-repo" },
                    { "id": 600002, "full_name": "manual-org/manual-repo" }
                  ]
                }
                """;
        deliverAndProcess("lc-repos-removed", "installation_repositories", removedPayload);

        assertThat(connectionRepository.findById(appConnectionA.getId()).orElseThrow().isActive()).isFalse();
        assertThat(connectionRepository.findById(manualConnectionB.getId()).orElseThrow().isActive()).isTrue();
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueA.getId())).hasSize(1);
        assertThat(activityRepository.count()).isEqualTo(1L);
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_APP_REPOSITORY_ACCESS_REVOKED))
                .hasSize(1);

        // installation_repositories.added restores existing connection (600001) without auto-connecting unlinked repo (600999)
        String addedPayload = """
                {
                  "action": "added",
                  "installation": { "id": 500001 },
                  "repositories_added": [
                    { "id": 600001, "full_name": "devpulse-org/app-repo" },
                    { "id": 600999, "full_name": "devpulse-org/unlinked-repo" }
                  ]
                }
                """;
        deliverAndProcess("lc-repos-added", "installation_repositories", addedPayload);

        assertThat(connectionRepository.findById(appConnectionA.getId()).orElseThrow().isActive()).isTrue();
        assertThat(connectionRepository.existsByGithubRepositoryId(600999L)).isFalse();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_APP_REPOSITORY_RESTORED))
                .hasSize(1);
    }

    @Test
    void malformedLifecyclePayloadFailsIntoRetryQueueAndConcurrencyFencingHolds() throws Exception {
        // Malformed installation payload (missing installation.id) -> fails up to maxAttempts -> FAILED -> retryable
        String badPayload = "{\"action\":\"suspend\"}";
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "lc-malformed-1")
                        .header("X-GitHub-Event", "installation")
                        .header("X-Hub-Signature-256", sign(badPayload))
                        .content(badPayload))
                .andExpect(status().isAccepted());

        int maxAttempts = gitHubProperties.getWorkerMaxAttempts();
        for (int i = 1; i <= maxAttempts; i++) {
            GitHubWebhookDelivery row = deliveryRepository.findByGithubDeliveryId("lc-malformed-1").orElseThrow();
            row.setNextAttemptAt(Instant.now().minusSeconds(1));
            deliveryRepository.saveAndFlush(row);
            assertThat(webhookWorker.processNextBatch()).isZero();
        }

        GitHubWebhookDelivery failed = deliveryRepository.findByGithubDeliveryId("lc-malformed-1").orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(WebhookDeliveryStatus.FAILED);
        assertThat(failed.getAttempts()).isEqualTo(maxAttempts);

        // Concurrent SKIP LOCKED + stale claim token fencing on a lifecycle delivery
        String validSuspend = "{\"action\":\"suspend\",\"installation\":{\"id\":500001}}";
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "lc-conc-1")
                        .header("X-GitHub-Event", "installation")
                        .header("X-Hub-Signature-256", sign(validSuspend))
                        .content(validSuspend))
                .andExpect(status().isAccepted());

        GitHubWebhookDelivery queuedLifecycle = deliveryRepository.findByGithubDeliveryId("lc-conc-1").orElseThrow();
        assertThat(webhookService.processClaimedDelivery(queuedLifecycle.getId(), UUID.randomUUID())).isFalse();

        CountDownLatch t1Locked = new CountDownLatch(1);
        CountDownLatch releaseT1 = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<List<GitHubWebhookDelivery>> f1 = pool.submit(() -> txTemplate.execute(status -> {
                List<GitHubWebhookDelivery> claimed = deliveryRepository.findEligibleForClaim(Instant.now(), 10);
                t1Locked.countDown();
                try {
                    releaseT1.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                return claimed;
            }));
            assertThat(t1Locked.await(5, TimeUnit.SECONDS)).isTrue();
            Future<List<GitHubWebhookDelivery>> f2 = pool.submit(() -> txTemplate.execute(status ->
                    deliveryRepository.findEligibleForClaim(Instant.now(), 10)
            ));
            assertThat(f2.get(5, TimeUnit.SECONDS)).isEmpty();
            releaseT1.countDown();
            assertThat(f1.get(5, TimeUnit.SECONDS)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }

        assertThat(webhookService.processClaimedDelivery(failed.getId(), UUID.randomUUID())).isFalse();
    }

    @Test
    void additionalLifecycleEdgeCasesPullRequestSuspendedMalformedArraysAndOrdering() throws Exception {
        // 1. installation.created on already ACTIVE installation is an idempotent no-op
        deliverAndProcess("lc-created-active", "installation", "{\"action\":\"created\",\"installation\":{\"id\":500001}}");
        assertThat(installationRepository.findById(installationA.getId()).orElseThrow().getStatus())
                .isEqualTo(GitHubInstallationStatus.ACTIVE);

        // 2. Duplicate lifecycle processing (different delivery IDs sending suspend twice) emits only one transition
        deliverAndProcess("lc-suspend-dup-1", "installation", "{\"action\":\"suspend\",\"installation\":{\"id\":500001}}");
        deliverAndProcess("lc-suspend-dup-2", "installation", "{\"action\":\"suspend\",\"installation\":{\"id\":500001}}");
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_APP_INSTALLATION_SUSPENDED))
                .hasSize(1);

        // 3. pull_request rejected while installation is SUSPENDED
        String prPayload = """
                {
                  "action": "opened",
                  "repository": { "id": 600001 },
                  "installation": { "id": 500001 },
                  "pull_request": {
                    "number": 42,
                    "title": "PRA-1 Suspended PR",
                    "state": "open",
                    "html_url": "https://github.com/devpulse-org/app-repo/pull/42",
                    "user": { "login": "octocat" }
                  }
                }
                """;
        deliverAndProcess("lc-pr-while-suspended", "pull_request", prPayload);
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueA.getId())).isEmpty();

        // 4. installation_repositories.added while SUSPENDED does not make a deactivated repo operational
        txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                "UPDATE github_repositories SET active = FALSE WHERE id = ?", appConnectionA.getId()
        ));
        String addedWhileSuspended = """
                {
                  "action": "added",
                  "installation": { "id": 500001 },
                  "repositories_added": [ { "id": 600001 } ]
                }
                """;
        deliverAndProcess("lc-added-while-suspended", "installation_repositories", addedWhileSuspended);
        assertThat(connectionRepository.findById(appConnectionA.getId()).orElseThrow().isActive()).isFalse();

        // 5. Malformed repositories_removed array (missing / invalid ID) fails processing rather than succeeding
        String badReposPayload = "{\"action\":\"removed\",\"installation\":{\"id\":500001},\"repositories_removed\":[{\"id\":-5}]}";
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "lc-bad-repos-1")
                        .header("X-GitHub-Event", "installation_repositories")
                        .header("X-Hub-Signature-256", sign(badReposPayload))
                        .content(badReposPayload))
                .andExpect(status().isAccepted());
        GitHubWebhookDelivery badRow = deliveryRepository.findByGithubDeliveryId("lc-bad-repos-1").orElseThrow();
        badRow.setNextAttemptAt(Instant.now().minusSeconds(1));
        deliveryRepository.saveAndFlush(badRow);
        assertThat(webhookWorker.processNextBatch()).isZero();
        GitHubWebhookDelivery afterBadFail = deliveryRepository.findByGithubDeliveryId("lc-bad-repos-1").orElseThrow();
        assertThat(afterBadFail.getAttempts()).isEqualTo(1);
        assertThat(afterBadFail.getLastError()).contains("Malformed repository id");

        // 6. After DELETED, installation_repositories.added cannot reactivate the connection
        deliverAndProcess("lc-delete-terminal", "installation", "{\"action\":\"deleted\",\"installation\":{\"id\":500001}}");
        deliverAndProcess("lc-added-after-delete", "installation_repositories", addedWhileSuspended);
        assertThat(installationRepository.findById(installationA.getId()).orElseThrow().getStatus())
                .isEqualTo(GitHubInstallationStatus.DELETED);
        assertThat(connectionRepository.findById(appConnectionA.getId()).orElseThrow().isActive()).isFalse();
    }

    private void deliverAndProcess(String deliveryId, String eventType, String payload) throws Exception {
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-GitHub-Event", eventType)
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        assertThat(webhookWorker.processNextBatch()).isEqualTo(1);
    }

    private String pushPayload(long repoId, long installationId, String sha, String message) {
        return """
                {
                  "ref": "refs/heads/main",
                  "repository": { "id": %d },
                  "installation": { "id": %d },
                  "commits": [
                    {
                      "id": "%s",
                      "message": "%s",
                      "url": "https://github.com/devpulse-org/app-repo/commit/%s",
                      "author": { "username": "octocat" }
                    }
                  ]
                }
                """.formatted(repoId, installationId, sha, message, sha);
    }

    private String sign(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(gitHubProperties.getWebhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        return "sha256=" + HexFormat.of().formatHex(digest);
    }
}
