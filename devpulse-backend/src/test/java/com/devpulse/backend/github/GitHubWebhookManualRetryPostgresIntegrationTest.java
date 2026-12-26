package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.dto.GitHubWebhookHealthResponse;
import com.devpulse.backend.github.dto.GitHubWebhookRetryResponse;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.GitHubWebhookRetryHistory;
import com.devpulse.backend.github.entity.GitHubWebhookRetryOutcome;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.exception.GitHubWebhookDeliveryConflictException;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.repository.GitHubWebhookRetryHistoryRepository;
import com.devpulse.backend.github.service.GitHubWebhookObservabilityService;
import com.devpulse.backend.github.service.GitHubWebhookService;
import com.devpulse.backend.github.service.GitHubWebhookWorker;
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
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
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
class GitHubWebhookManualRetryPostgresIntegrationTest {

    private static final long GITHUB_REPO_ID = 777888999L;

    @MockitoBean
    private S3Client s3Client;

    @MockitoSpyBean
    private GitHubIssueReferenceRepository referenceRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
    private GitHubRepositoryConnectionRepository connectionRepository;

    @Autowired
    private GitHubWebhookDeliveryRepository deliveryRepository;

    @Autowired
    private GitHubWebhookRetryHistoryRepository retryHistoryRepository;

    @Autowired
    private GitHubWebhookObservabilityService observabilityService;

    @Autowired
    private GitHubWebhookWorker webhookWorker;

    @Autowired
    private GitHubWebhookService webhookService;

    @Autowired
    private GitHubProperties gitHubProperties;

    private TransactionTemplate txTemplate;
    private User adminUser;
    private Workspace workspace;
    private Project project;
    private Issue issue;

    @BeforeEach
    void setUp() {
        txTemplate = new TransactionTemplate(transactionManager);
        reset(referenceRepository);
        jdbcTemplate.execute("""
                TRUNCATE TABLE
                    github_webhook_retry_history,
                    github_webhook_deliveries,
                    github_issue_references,
                    github_repositories,
                    outbox_events,
                    issue_activities,
                    issues,
                    projects,
                    workspace_members,
                    workspaces,
                    users
                CASCADE
                """);

        adminUser = userRepository.saveAndFlush(new User("Retry Admin", "retry.admin@devpulse.local", "hashed-pw"));
        workspace = workspaceRepository.saveAndFlush(new Workspace("Retry WS", "retry-ws", null, adminUser));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspace, adminUser, WorkspaceRole.ADMIN));
        project = projectRepository.saveAndFlush(
                new Project(workspace, "Retry Project", "RTY", null, ProjectStatus.ACTIVE, adminUser)
        );
        issue = issueRepository.saveAndFlush(new Issue(
                project,
                "RTY-1",
                "Test retry issue",
                null,
                IssueType.TASK,
                IssueStatus.TODO,
                IssuePriority.MEDIUM,
                adminUser,
                null,
                null
        ));
        connectionRepository.saveAndFlush(new GitHubRepositoryConnection(
                project,
                GITHUB_REPO_ID,
                "devpulse-org",
                "retry-repo",
                "devpulse-org/retry-repo",
                "https://github.com/devpulse-org/retry-repo",
                "main",
                null
        ));
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.execute("""
                TRUNCATE TABLE
                    github_webhook_retry_history,
                    github_webhook_deliveries,
                    github_issue_references,
                    github_repositories,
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
    void manualRetryAtMaxAttemptsIsClaimedAndProcessedSuccessfully() {
        GitHubWebhookDelivery delivery = createDelivery("deliv-max-success", "sha-max-1");

        doThrow(new RuntimeException("Transient DB error"))
                .when(referenceRepository)
                .insertIfAbsent(any(), any(Long.class), any(), any(), any(), any(), any(), any(), any());

        int maxAttempts = gitHubProperties.getWorkerMaxAttempts();
        for (int i = 1; i <= maxAttempts; i++) {
            makeEligibleNow(delivery.getId());
            assertThat(webhookWorker.processNextBatch()).isZero();
        }

        GitHubWebhookDelivery failed = deliveryRepository.findById(delivery.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(WebhookDeliveryStatus.FAILED);
        assertThat(failed.getAttempts()).isEqualTo(maxAttempts);

        reset(referenceRepository);

        GitHubWebhookRetryResponse retryRes = observabilityService.retryFailedDelivery(
                workspace.getId(), project.getId(), delivery.getId(), adminUser.getId()
        );
        assertThat(retryRes.status()).isEqualTo(WebhookDeliveryStatus.RECEIVED);
        assertThat(retryRes.previousAttempts()).isEqualTo(maxAttempts);

        GitHubWebhookDelivery queued = deliveryRepository.findById(delivery.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(WebhookDeliveryStatus.RECEIVED);
        assertThat(queued.getAttempts()).isEqualTo(maxAttempts);

        int processed = webhookWorker.processNextBatch();
        assertThat(processed).isEqualTo(1);

        GitHubWebhookDelivery completed = deliveryRepository.findById(delivery.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(WebhookDeliveryStatus.PROCESSED);
        assertThat(completed.getAttempts()).isEqualTo(maxAttempts);
        assertThat(completed.getProcessedAt()).isNotNull();
        assertThat(completed.getClaimToken()).isNull();
        assertThat(completed.getLockedAt()).isNull();
        assertThat(completed.getLockedBy()).isNull();
        assertThat(completed.getLastError()).isNull();

        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issue.getId())).hasSize(1);

        GitHubWebhookRetryHistory history = retryHistoryRepository.findById(retryRes.retryAuditId()).orElseThrow();
        assertThat(history.getOutcome()).isEqualTo(GitHubWebhookRetryOutcome.PROCESSED);
        assertThat(history.getCompletedAt()).isNotNull();
        assertThat(history.getOutcomeError()).isNull();
        assertThat(history.getPreviousAttempts()).isEqualTo(maxAttempts);
    }

    @Test
    void manualRetryFailureIncrementsAttemptsOnceAndReturnsToFailed() {
        int maxAttempts = gitHubProperties.getWorkerMaxAttempts();
        GitHubWebhookDelivery delivery = createFailedDelivery("deliv-max-fail", "sha-fail-1", maxAttempts, "Initial error");
        Instant previousFailedAt = delivery.getLastFailedAt();

        GitHubWebhookRetryResponse retryRes = observabilityService.retryFailedDelivery(
                workspace.getId(), project.getId(), delivery.getId(), adminUser.getId()
        );
        assertThat(retryRes.status()).isEqualTo(WebhookDeliveryStatus.RECEIVED);

        doThrow(new RuntimeException("Controlled retry failure"))
                .when(referenceRepository)
                .insertIfAbsent(any(), any(Long.class), any(), any(), any(), any(), any(), any(), any());

        int processed = webhookWorker.processNextBatch();
        assertThat(processed).isZero();

        GitHubWebhookDelivery afterFail = deliveryRepository.findById(delivery.getId()).orElseThrow();
        assertThat(afterFail.getAttempts()).isEqualTo(maxAttempts + 1);
        assertThat(afterFail.getStatus()).isEqualTo(WebhookDeliveryStatus.FAILED);
        assertThat(afterFail.getLastError()).isEqualTo("Controlled retry failure");
        assertThat(afterFail.getLastFailedAt()).isAfter(previousFailedAt);
        assertThat(afterFail.getClaimToken()).isNull();
        assertThat(afterFail.getLockedAt()).isNull();

        GitHubWebhookRetryHistory history = retryHistoryRepository.findById(retryRes.retryAuditId()).orElseThrow();
        assertThat(history.getOutcome()).isEqualTo(GitHubWebhookRetryOutcome.FAILED);
        assertThat(history.getCompletedAt()).isNotNull();
        assertThat(history.getOutcomeError()).isEqualTo("Controlled retry failure");
        assertThat(history.getPreviousAttempts()).isEqualTo(maxAttempts);
        assertThat(history.getPreviousLastError()).isEqualTo("Initial error");
    }

    @Test
    void concurrentManualRetryRequestsSerializeAndAllowOnlyOne() throws Exception {
        int maxAttempts = gitHubProperties.getWorkerMaxAttempts();
        GitHubWebhookDelivery delivery = createFailedDelivery("deliv-concurrent", "sha-conc-1", maxAttempts, "Boom");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        return observabilityService.retryFailedDelivery(
                                workspace.getId(), project.getId(), delivery.getId(), adminUser.getId()
                        );
                    } catch (RuntimeException ex) {
                        return ex;
                    }
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            Object r1 = futures.get(0).get(10, TimeUnit.SECONDS);
            Object r2 = futures.get(1).get(10, TimeUnit.SECONDS);

            List<Object> results = List.of(r1, r2);
            long successes = results.stream().filter(GitHubWebhookRetryResponse.class::isInstance).count();
            long conflicts = results.stream().filter(GitHubWebhookDeliveryConflictException.class::isInstance).count();

            assertThat(successes).isEqualTo(1L);
            assertThat(conflicts).isEqualTo(1L);

            GitHubWebhookDelivery reloaded = deliveryRepository.findById(delivery.getId()).orElseThrow();
            assertThat(reloaded.getStatus()).isEqualTo(WebhookDeliveryStatus.RECEIVED);

            List<GitHubWebhookRetryHistory> histories = retryHistoryRepository.findAll();
            assertThat(histories).hasSize(1);
            assertThat(histories.get(0).getOutcome()).isEqualTo(GitHubWebhookRetryOutcome.QUEUED);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void workerClaimAndStaleTokenProtectionAfterManualRetry() {
        int maxAttempts = gitHubProperties.getWorkerMaxAttempts();
        GitHubWebhookDelivery delivery = createFailedDelivery("deliv-claim-guard", "sha-guard-1", maxAttempts, "Err");

        GitHubWebhookRetryResponse retryRes = observabilityService.retryFailedDelivery(
                workspace.getId(), project.getId(), delivery.getId(), adminUser.getId()
        );

        List<GitHubWebhookDelivery> claimed = webhookWorker.claimNextBatch("worker-1");
        assertThat(claimed).hasSize(1);
        GitHubWebhookDelivery claimedDelivery = claimed.get(0);
        assertThat(claimedDelivery.getId()).isEqualTo(delivery.getId());
        assertThat(claimedDelivery.getStatus()).isEqualTo(WebhookDeliveryStatus.PROCESSING);
        assertThat(claimedDelivery.getClaimToken()).isNotNull();

        UUID staleToken = UUID.randomUUID();
        assertThat(webhookService.processClaimedDelivery(delivery.getId(), staleToken)).isFalse();
        assertThat(webhookWorker.recordFailureAndScheduleRetry(delivery.getId(), staleToken, new RuntimeException("stale")))
                .isZero();

        assertThatThrownBy(() -> observabilityService.retryFailedDelivery(
                workspace.getId(), project.getId(), delivery.getId(), adminUser.getId()
        )).isInstanceOf(GitHubWebhookDeliveryConflictException.class);

        assertThat(webhookService.processClaimedDelivery(delivery.getId(), claimedDelivery.getClaimToken())).isTrue();

        GitHubWebhookDelivery completed = deliveryRepository.findById(delivery.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(WebhookDeliveryStatus.PROCESSED);
        assertThat(completed.getClaimToken()).isNull();

        GitHubWebhookRetryHistory history = retryHistoryRepository.findById(retryRes.retryAuditId()).orElseThrow();
        assertThat(history.getOutcome()).isEqualTo(GitHubWebhookRetryOutcome.PROCESSED);
    }

    @Test
    void abandonedProcessingRecoveryDuringManualRetryPreservesAuditHistory() {
        int maxAttempts = gitHubProperties.getWorkerMaxAttempts();
        GitHubWebhookDelivery delivery = createFailedDelivery(
                "deliv-abandoned", "sha-abandoned-1", maxAttempts, "Initial failure"
        );

        GitHubWebhookRetryResponse retryRes = observabilityService.retryFailedDelivery(
                workspace.getId(), project.getId(), delivery.getId(), adminUser.getId()
        );

        List<GitHubWebhookDelivery> claimedByA = webhookWorker.claimNextBatch("worker-A");
        assertThat(claimedByA).hasSize(1);
        UUID tokenA = claimedByA.get(0).getClaimToken();

        // Simulate worker-A abandoning the claim past workerLockTimeoutSeconds
        Instant staleLockedAt = Instant.now().minusSeconds(gitHubProperties.getWorkerLockTimeoutSeconds() + 30);
        txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                "UPDATE github_webhook_deliveries SET locked_at = ? WHERE id = ?",
                java.sql.Timestamp.from(staleLockedAt),
                delivery.getId()
        ));

        int recovered = webhookWorker.recoverAbandonedProcessingDeliveries();
        assertThat(recovered).isEqualTo(1);

        GitHubWebhookDelivery afterRecovery = deliveryRepository.findById(delivery.getId()).orElseThrow();
        assertThat(afterRecovery.getStatus()).isEqualTo(WebhookDeliveryStatus.RECEIVED);
        assertThat(afterRecovery.getLockedAt()).isNull();
        assertThat(afterRecovery.getLockedBy()).isNull();
        assertThat(afterRecovery.getClaimToken()).isNull();
        assertThat(afterRecovery.getAttempts()).isEqualTo(maxAttempts);

        GitHubWebhookRetryHistory queuedHistory = retryHistoryRepository.findById(retryRes.retryAuditId()).orElseThrow();
        assertThat(queuedHistory.getOutcome()).isEqualTo(GitHubWebhookRetryOutcome.QUEUED);

        List<GitHubWebhookDelivery> claimedByB = webhookWorker.claimNextBatch("worker-B");
        assertThat(claimedByB).hasSize(1);
        UUID tokenB = claimedByB.get(0).getClaimToken();
        assertThat(tokenB).isNotEqualTo(tokenA);

        assertThat(webhookService.processClaimedDelivery(delivery.getId(), tokenB)).isTrue();

        GitHubWebhookRetryHistory completedHistory = retryHistoryRepository.findById(retryRes.retryAuditId()).orElseThrow();
        assertThat(completedHistory.getOutcome()).isEqualTo(GitHubWebhookRetryOutcome.PROCESSED);
        assertThat(completedHistory.getCompletedAt()).isNotNull();
        assertThat(completedHistory.getPreviousAttempts()).isEqualTo(maxAttempts);
        assertThat(completedHistory.getPreviousLastError()).isEqualTo("Initial failure");
    }

    @Test
    void flywayV14AndV15SchemaConstraintsNullLastFailedAtAndDeletionBehavior() {
        List<String> versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = TRUE ORDER BY installed_rank",
                String.class
        );
        assertThat(versions).contains("14", "15");

        Map<String, Object> lastFailedAtCol = jdbcTemplate.queryForMap("""
                SELECT data_type, is_nullable
                FROM information_schema.columns
                WHERE table_schema = 'public'
                  AND table_name = 'github_webhook_deliveries'
                  AND column_name = 'last_failed_at'
                """);
        assertThat(lastFailedAtCol.get("data_type")).isEqualTo("timestamp with time zone");
        assertThat(lastFailedAtCol.get("is_nullable")).isEqualTo("YES");

        String uniqueIndexDef = jdbcTemplate.queryForObject("""
                SELECT indexdef
                FROM pg_indexes
                WHERE schemaname = 'public'
                  AND tablename = 'github_webhook_retry_history'
                  AND indexname = 'uq_gh_retry_history_queued'
                """, String.class);
        assertThat(uniqueIndexDef).contains("CREATE UNIQUE INDEX");
        assertThat(uniqueIndexDef).contains("WHERE ((outcome)::text = 'QUEUED'::text)");

        // Historical FAILED delivery with null last_failed_at is handled cleanly
        GitHubWebhookDelivery historical = createFailedDelivery("deliv-historical", "sha-hist-1", 5, "Legacy fail");
        txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                "UPDATE github_webhook_deliveries SET last_failed_at = NULL WHERE id = ?",
                historical.getId()
        ));

        List<GitHubWebhookDelivery> recent = deliveryRepository.findRecentFailedDeliveries(
                GITHUB_REPO_ID, PageRequest.of(0, 10)
        );
        assertThat(recent).hasSize(1);
        assertThat(recent.get(0).getLastFailedAt()).isNull();

        GitHubWebhookHealthResponse health = observabilityService.getWebhookHealth(
                workspace.getId(), project.getId(), adminUser.getId()
        );
        assertThat(health.recentFailures()).hasSize(1);
        assertThat(health.recentFailures().get(0).lastFailedAt()).isNull();

        // Unique partial index rejects a second QUEUED row for the same delivery_id
        observabilityService.retryFailedDelivery(
                workspace.getId(), project.getId(), historical.getId(), adminUser.getId()
        );
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> jdbcTemplate.update("""
                INSERT INTO github_webhook_retry_history
                    (delivery_id, requested_by_user_id, previous_status, previous_attempts, outcome)
                VALUES (?, ?, 'FAILED', 5, 'QUEUED')
                """, historical.getId(), adminUser.getId())))
                .isInstanceOf(DataIntegrityViolationException.class);

        // User deletion is restricted while retry history references the user
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status ->
                jdbcTemplate.update("DELETE FROM users WHERE id = ?", adminUser.getId())
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Delivery deletion cascades to github_webhook_retry_history
        txTemplate.executeWithoutResult(status ->
                jdbcTemplate.update("DELETE FROM github_webhook_deliveries WHERE id = ?", historical.getId())
        );
        Integer remainingHistory = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM github_webhook_retry_history WHERE delivery_id = ?",
                Integer.class,
                historical.getId()
        );
        assertThat(remainingHistory).isZero();
    }

    private GitHubWebhookDelivery createDelivery(String deliveryId, String commitSha) {
        GitHubWebhookDelivery delivery = new GitHubWebhookDelivery(
                deliveryId,
                "push",
                GITHUB_REPO_ID,
                Map.of(
                        "ref", "refs/heads/main",
                        "repository", Map.of("id", GITHUB_REPO_ID),
                        "commits", List.of(Map.of(
                                "id", commitSha,
                                "message", "RTY-1 webhook test",
                                "url", "https://github.com/devpulse-org/retry-repo/commit/" + commitSha,
                                "author", Map.of("username", "octocat")
                        ))
                )
        );
        delivery.setStatus(WebhookDeliveryStatus.RECEIVED);
        delivery.setAttempts(0);
        return deliveryRepository.saveAndFlush(delivery);
    }

    private GitHubWebhookDelivery createFailedDelivery(String deliveryId, String commitSha, int attempts, String lastError) {
        GitHubWebhookDelivery delivery = createDelivery(deliveryId, commitSha);
        delivery.setStatus(WebhookDeliveryStatus.FAILED);
        delivery.setAttempts(attempts);
        delivery.setLastError(lastError);
        delivery.setLastFailedAt(Instant.now().minusSeconds(60));
        return deliveryRepository.saveAndFlush(delivery);
    }

    private void makeEligibleNow(UUID deliveryId) {
        GitHubWebhookDelivery row = deliveryRepository.findById(deliveryId).orElseThrow();
        row.setNextAttemptAt(Instant.now().minusSeconds(1));
        deliveryRepository.saveAndFlush(row);
    }
}
