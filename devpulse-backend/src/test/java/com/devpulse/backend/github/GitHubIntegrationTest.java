package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.entity.GitHubIssueReference;
import com.devpulse.backend.github.entity.GitHubReferenceType;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.service.GitHubWebhookService;
import com.devpulse.backend.github.service.GitHubWebhookWorker;
import com.devpulse.backend.issue.activity.entity.IssueActivity;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.repository.IssueActivityRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = {
        "app.outbox.enabled=false",
        "app.github.worker-enabled=false",
        "spring.task.scheduling.enabled=false"
})
@ActiveProfiles("dev")
class GitHubIntegrationTest {

    private static final String ADMIN_EMAIL = "gh.admin@devpulse.local";
    private static final String MEMBER_EMAIL = "gh.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "gh.outsider@devpulse.local";
    private static final String PASSWORD = "StrongPassword123";
    private static final List<String> TEST_EMAILS = List.of(ADMIN_EMAIL, MEMBER_EMAIL, OUTSIDER_EMAIL);

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private GitHubRepositoryConnectionRepository connectionRepository;

    @Autowired
    private GitHubWebhookDeliveryRepository deliveryRepository;

    @MockitoSpyBean
    private GitHubIssueReferenceRepository referenceRepository;

    @Autowired
    private IssueActivityRepository activityRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private GitHubProperties gitHubProperties;

    @Autowired
    private GitHubWebhookWorker webhookWorker;

    @Autowired
    private GitHubWebhookService webhookService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private MockMvc mockMvc;
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        transactionTemplate = new TransactionTemplate(transactionManager);
        reset(referenceRepository);
        cleanupTestData();
    }

    @AfterEach
    void tearDown() {
        reset(referenceRepository);
        cleanupTestData();
    }

    private void cleanupTestData() {
        deliveryRepository.deleteAll();
        outboxEventRepository.deleteAll();

        List<User> testUsers = TEST_EMAILS.stream()
                .map(userRepository::findByEmailIgnoreCase)
                .flatMap(java.util.Optional::stream)
                .toList();
        if (testUsers.isEmpty()) {
            return;
        }
        List<UUID> userIds = testUsers.stream().map(User::getId).toList();

        List<Workspace> owned = workspaceRepository.findAll().stream()
                .filter(w -> userIds.contains(w.getCreatedBy().getId()))
                .toList();
        workspaceRepository.deleteAll(owned);

        List<RefreshToken> tokens = refreshTokenRepository.findAll().stream()
                .filter(t -> userIds.contains(t.getUser().getId()))
                .toList();
        refreshTokenRepository.deleteAll(tokens);

        userRepository.deleteAll(testUsers);
    }

    @Test
    void repositoryConnectionRbacValidationAndConflictHandling() throws Exception {
        String adminToken = registerAndGetToken("GH Admin", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("GH Member", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("GH Outsider", OUTSIDER_EMAIL);

        String workspaceId = createWorkspace(adminToken, "GH Workspace", "gh-ws");
        addMember(adminToken, workspaceId, MEMBER_EMAIL, "MEMBER");
        String projectId = createProject(adminToken, workspaceId, "GH Project", "GTH");
        String secondProjectId = createProject(adminToken, workspaceId, "Second Project", "SEC");

        String githubUrl = "/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/github";

        String connectBody = """
                {
                  "githubRepositoryId": 9001001,
                  "ownerLogin": "devpulse-org",
                  "repositoryName": "backend",
                  "htmlUrl": "https://github.com/devpulse-org/backend",
                  "defaultBranch": "main"
                }
                """;
        mockMvc.perform(post(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(connectBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(post(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "githubRepositoryId": 9001001,
                                  "ownerLogin": "devpulse-org",
                                  "repositoryName": "backend",
                                  "htmlUrl": "https://evil.example.com/devpulse-org/backend"
                                }
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(connectBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.githubRepositoryId").value(9001001))
                .andExpect(jsonPath("$.fullName").value("devpulse-org/backend"));

        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_REPOSITORY_CONNECTED))
                .hasSize(1);

        mockMvc.perform(get(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("devpulse-org/backend"));

        mockMvc.perform(post(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(connectBody))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + secondProjectId + "/github")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(connectBody))
                .andExpect(status().isConflict());

        mockMvc.perform(delete(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete(githubUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(connectionRepository.findByProjectId(UUID.fromString(projectId))).isEmpty();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_REPOSITORY_DISCONNECTED))
                .hasSize(1);
    }

    @Test
    void webhookIngestionSecurityConcurrencyAndStateDeduplication() throws Exception {
        String adminToken = registerAndGetToken("GH Admin", ADMIN_EMAIL);
        String workspaceId = createWorkspace(adminToken, "Ingest WS", "gh-ing-ws");
        String projectId = createProject(adminToken, workspaceId, "Ingest Proj", "ING");
        createIssue(adminToken, workspaceId, projectId, "Ingest Issue");

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/github")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "githubRepositoryId": 111222,
                                  "ownerLogin": "devpulse-org",
                                  "repositoryName": "ingest",
                                  "htmlUrl": "https://github.com/devpulse-org/ingest"
                                }
                                """))
                .andExpect(status().isCreated());

        String payload = """
                {
                  "ref": "refs/heads/main",
                  "repository": { "id": 111222 },
                  "commits": [
                    { "id": "sha111", "message": "ING-1 commit", "url": "https://github.com/devpulse-org/ingest/commit/sha111" }
                  ]
                }
                """;

        // 1. Missing/invalid signature -> 401, no DB record
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "bad-sig-1")
                        .header("X-GitHub-Event", "push")
                        .content(payload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "bad-sig-2")
                        .header("X-GitHub-Event", "push")
                        .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))
                        .content(payload))
                .andExpect(status().isUnauthorized());

        // 2. Oversized payload (> maxWebhookPayloadBytes) -> 400, no DB record
        byte[] oversized = new byte[gitHubProperties.getMaxWebhookPayloadBytes() + 1];
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "oversized-1")
                        .header("X-GitHub-Event", "push")
                        .header("X-Hub-Signature-256", signBytes(oversized))
                        .content(oversized))
                .andExpect(status().isBadRequest());

        // 3. Missing/blank delivery ID or event type -> 400, no DB record
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Event", "push")
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "no-event-1")
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isBadRequest());

        assertThat(deliveryRepository.findAll()).isEmpty();

        // 4. Concurrent duplicate ingestion -> only 1 RECEIVED row, HTTP 202, NO synchronous business processing
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/webhooks/github")
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("X-GitHub-Delivery", "concurrent-deliv-1")
                                .header("X-GitHub-Event", "push")
                                .header("X-Hub-Signature-256", sign(payload))
                                .content(payload))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/webhooks/github")
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("X-GitHub-Delivery", "concurrent-deliv-1")
                                .header("X-GitHub-Event", "push")
                                .header("X-Hub-Signature-256", sign(payload))
                                .content(payload))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(f1.get(5, TimeUnit.SECONDS)).isEqualTo(202);
            assertThat(f2.get(5, TimeUnit.SECONDS)).isEqualTo(202);
        } finally {
            pool.shutdownNow();
        }

        List<GitHubWebhookDelivery> deliveries = deliveryRepository.findAll();
        assertThat(deliveries).hasSize(1);
        GitHubWebhookDelivery persisted = deliveries.get(0);
        assertThat(persisted.getStatus()).isEqualTo(WebhookDeliveryStatus.RECEIVED);
        assertThat(persisted.getAttempts()).isZero();
        // Controller must NOT synchronously create issue references
        assertThat(referenceRepository.findAll()).isEmpty();

        // 5. Duplicate ingestion in RECEIVED, PROCESSING, PROCESSED, and FAILED states
        for (WebhookDeliveryStatus state : List.of(
                WebhookDeliveryStatus.RECEIVED,
                WebhookDeliveryStatus.PROCESSING,
                WebhookDeliveryStatus.PROCESSED,
                WebhookDeliveryStatus.FAILED
        )) {
            persisted.setStatus(state);
            deliveryRepository.saveAndFlush(persisted);

            mockMvc.perform(post("/api/v1/webhooks/github")
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("X-GitHub-Delivery", "concurrent-deliv-1")
                            .header("X-GitHub-Event", "push")
                            .header("X-Hub-Signature-256", sign(payload))
                            .content(payload))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.status").value("DUPLICATE_ACCEPTED"));

            assertThat(deliveryRepository.findByGithubDeliveryId("concurrent-deliv-1").orElseThrow().getAttempts())
                    .isZero();
        }
    }

    @Test
    void workerClaimingSkipLockedRetryCrashRecoveryAndAtomicRollback() throws Exception {
        String adminToken = registerAndGetToken("GH Admin", ADMIN_EMAIL);
        String workspaceId = createWorkspace(adminToken, "Worker WS", "gh-wrk-ws");
        String projectId = createProject(adminToken, workspaceId, "Worker Proj", "WRK");
        String issueId = createIssue(adminToken, workspaceId, projectId, "Worker Issue");

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/github")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "githubRepositoryId": 333444,
                                  "ownerLogin": "devpulse-org",
                                  "repositoryName": "worker-repo",
                                  "htmlUrl": "https://github.com/devpulse-org/worker-repo"
                                }
                                """))
                .andExpect(status().isCreated());

        String payload = """
                {
                  "ref": "refs/heads/main",
                  "repository": { "id": 333444 },
                  "commits": [
                    { "id": "wrksha1", "message": "WRK-1 fix", "url": "https://github.com/devpulse-org/worker-repo/commit/wrksha1" }
                  ]
                }
                """;
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "wrk-deliv-1")
                        .header("X-GitHub-Event", "push")
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted());

        // 1. Concurrent FOR UPDATE SKIP LOCKED: two workers cannot claim the same delivery
        CountDownLatch t1Locked = new CountDownLatch(1);
        CountDownLatch releaseT1 = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<List<GitHubWebhookDelivery>> f1 = pool.submit(() -> transactionTemplate.execute(status -> {
                List<GitHubWebhookDelivery> claimed = deliveryRepository.findEligibleForClaim(Instant.now(), 10);
                t1Locked.countDown();
                try {
                    releaseT1.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                return claimed;
            }));
            assertThat(t1Locked.await(5, TimeUnit.SECONDS)).isTrue();
            Future<List<GitHubWebhookDelivery>> f2 = pool.submit(() -> transactionTemplate.execute(status ->
                    deliveryRepository.findEligibleForClaim(Instant.now(), 10)
            ));
            assertThat(f2.get(5, TimeUnit.SECONDS)).isEmpty();
            releaseT1.countDown();
            assertThat(f1.get(5, TimeUnit.SECONDS)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }

        // 2. Processing failure rolls back references, activities, outbox events, and schedules retry; maxAttempts -> FAILED
        doThrow(new RuntimeException("Simulated DB failure during processing"))
                .when(referenceRepository)
                .insertIfAbsent(any(), any(Long.class), any(), any(), any(), any(), any(), any(), any());

        int maxAttempts = gitHubProperties.getWorkerMaxAttempts();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            // Make eligible immediately for test
            GitHubWebhookDelivery row = deliveryRepository.findByGithubDeliveryId("wrk-deliv-1").orElseThrow();
            row.setNextAttemptAt(Instant.now().minusSeconds(1));
            deliveryRepository.saveAndFlush(row);

            int processed = webhookWorker.processNextBatch();
            assertThat(processed).isZero();

            GitHubWebhookDelivery afterFail = deliveryRepository.findByGithubDeliveryId("wrk-deliv-1").orElseThrow();
            assertThat(afterFail.getAttempts()).isEqualTo(attempt);
            assertThat(afterFail.getLastError()).contains("Simulated DB failure");
            if (attempt < maxAttempts) {
                assertThat(afterFail.getStatus()).isEqualTo(WebhookDeliveryStatus.RECEIVED);
                assertThat(afterFail.getNextAttemptAt()).isAfter(Instant.now().minusSeconds(1));
            } else {
                assertThat(afterFail.getStatus()).isEqualTo(WebhookDeliveryStatus.FAILED);
            }
        }
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(UUID.fromString(issueId))).isEmpty();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_ISSUE_REFERENCED))
                .isEmpty();

        reset(referenceRepository);

        // 3. Stale PROCESSING delivery is recovered and processed cleanly on restart/poll
        GitHubWebhookDelivery stale = new GitHubWebhookDelivery(
                "wrk-stale-1",
                "push",
                333444L,
                Map.of(
                        "ref", "refs/heads/main",
                        "repository", Map.of("id", 333444),
                        "commits", List.of(Map.of(
                                "id", "wrksha2",
                                "message", "WRK-1 recovered",
                                "url", "https://github.com/devpulse-org/worker-repo/commit/wrksha2",
                                "author", Map.of("username", "octocat")
                        ))
                )
        );
        stale.setStatus(WebhookDeliveryStatus.PROCESSING);
        stale.setLockedBy("crashed-worker");
        stale.setLockedAt(Instant.now().minusSeconds(gitHubProperties.getWorkerLockTimeoutSeconds() + 30));
        deliveryRepository.saveAndFlush(stale);

        assertThat(webhookWorker.recoverAbandonedProcessingDeliveries()).isEqualTo(1);
        int processedCount = webhookWorker.processNextBatch();
        assertThat(processedCount).isEqualTo(1);

        GitHubWebhookDelivery recovered = deliveryRepository.findByGithubDeliveryId("wrk-stale-1").orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(WebhookDeliveryStatus.PROCESSED);
        assertThat(recovered.getProcessedAt()).isNotNull();
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(UUID.fromString(issueId))).hasSize(1);
    }

    @Test
    void branchCommitPullRequestLinkingActorSnapshotAndBusinessIdempotency() throws Exception {
        String adminToken = registerAndGetToken("GH Admin", ADMIN_EMAIL);
        String workspaceId = createWorkspace(adminToken, "Link WS", "gh-lnk-ws");
        String projectId = createProject(adminToken, workspaceId, "Link Proj", "GTH");
        String otherProjectId = createProject(adminToken, workspaceId, "Other Proj", "OTH");

        String issueId = createIssue(adminToken, workspaceId, projectId, "Link Issue");
        String otherIssueId = createIssue(adminToken, workspaceId, otherProjectId, "Other Issue");

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/github")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "githubRepositoryId": 777888,
                                  "ownerLogin": "devpulse-org",
                                  "repositoryName": "api",
                                  "htmlUrl": "https://github.com/devpulse-org/api"
                                }
                                """))
                .andExpect(status().isCreated());

        // 1. Push with branch name linking GTH-1 + duplicate commit entry in same payload + cross-project OTH-1
        String pushPayload = """
                {
                  "ref": "refs/heads/feature/GTH-1-oauth-fix",
                  "repository": { "id": 777888 },
                  "commits": [
                    {
                      "id": "abc1234567890def",
                      "message": "fix auth flow (ignore OTH-1)",
                      "url": "https://github.com/devpulse-org/api/commit/abc1234567890def",
                      "author": { "username": "octocat" }
                    },
                    {
                      "id": "abc1234567890def",
                      "message": "GTH-1 duplicate commit in same push",
                      "url": "https://github.com/devpulse-org/api/commit/abc1234567890def",
                      "author": { "username": "octocat" }
                    }
                  ]
                }
                """;
        ingestAndProcess("deliv-push-branch", "push", pushPayload);

        // Separate delivery with same commit SHA must NOT duplicate commit activity/outbox
        String pushRepeatSha = """
                {
                  "ref": "refs/heads/main",
                  "repository": { "id": 777888 },
                  "commits": [
                    {
                      "id": "abc1234567890def",
                      "message": "GTH-1 cherry-picked",
                      "url": "https://github.com/devpulse-org/api/commit/abc1234567890def",
                      "author": { "username": "octocat" }
                    }
                  ]
                }
                """;
        ingestAndProcess("deliv-push-repeat-sha", "push", pushRepeatSha);

        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(UUID.fromString(otherIssueId))).isEmpty();
        List<IssueActivity> commitActivities = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .filter(a -> a.getActivityType() == IssueActivityType.GITHUB_COMMIT_LINKED)
                .toList();
        assertThat(commitActivities).hasSize(1);
        assertThat(commitActivities.get(0).getActor()).isNull();
        assertThat(commitActivities.get(0).getActorNameSnapshot()).isEqualTo("GitHub: octocat");

        // 2. PR opened via head.ref branch -> GITHUB_PULL_REQUEST_OPENED; repeated opened -> no duplicate
        String prOpened = """
                {
                  "action": "opened",
                  "repository": { "id": 777888 },
                  "pull_request": {
                    "number": 42,
                    "title": "Implement OAuth fix",
                    "body": "No key in body",
                    "html_url": "https://github.com/devpulse-org/api/pull/42",
                    "state": "open",
                    "merged": false,
                    "user": { "login": "octocat" },
                    "head": { "ref": "feature/GTH-1-oauth", "sha": "headsha1" }
                  }
                }
                """;
        ingestAndProcess("deliv-pr-open-1", "pull_request", prOpened);
        ingestAndProcess("deliv-pr-open-2", "pull_request", prOpened);

        // 3. PR synchronize with new head sha -> GITHUB_PULL_REQUEST_UPDATED; repeated same sha -> no-op
        String prSync = """
                {
                  "action": "synchronize",
                  "repository": { "id": 777888 },
                  "pull_request": {
                    "number": 42,
                    "title": "Implement OAuth fix",
                    "body": "No key in body",
                    "html_url": "https://github.com/devpulse-org/api/pull/42",
                    "state": "open",
                    "merged": false,
                    "user": { "login": "octocat" },
                    "head": { "ref": "feature/GTH-1-oauth", "sha": "headsha2" }
                  }
                }
                """;
        ingestAndProcess("deliv-pr-sync-1", "pull_request", prSync);
        ingestAndProcess("deliv-pr-sync-2", "pull_request", prSync);

        // 4. PR edited with new title -> GITHUB_PULL_REQUEST_UPDATED
        String prEdited = """
                {
                  "action": "edited",
                  "repository": { "id": 777888 },
                  "pull_request": {
                    "number": 42,
                    "title": "Implement OAuth fix (updated)",
                    "body": "No key in body",
                    "html_url": "https://github.com/devpulse-org/api/pull/42",
                    "state": "open",
                    "merged": false,
                    "user": { "login": "octocat" },
                    "head": { "ref": "feature/GTH-1-oauth", "sha": "headsha2" }
                  }
                }
                """;
        ingestAndProcess("deliv-pr-edit-1", "pull_request", prEdited);

        // 5. PR merged -> GITHUB_PULL_REQUEST_MERGED once
        String prMerged = """
                {
                  "action": "closed",
                  "repository": { "id": 777888 },
                  "pull_request": {
                    "number": 42,
                    "title": "Implement OAuth fix (updated)",
                    "body": "No key in body",
                    "html_url": "https://github.com/devpulse-org/api/pull/42",
                    "state": "closed",
                    "merged": true,
                    "user": { "login": "octocat" },
                    "head": { "ref": "feature/GTH-1-oauth", "sha": "headsha2" }
                  }
                }
                """;
        ingestAndProcess("deliv-pr-merge-1", "pull_request", prMerged);
        ingestAndProcess("deliv-pr-merge-2", "pull_request", prMerged);

        // 6. PR first seen via synchronize (PR #99) -> GITHUB_PULL_REQUEST_UPDATED (never OPENED)
        String prFirstSeenSync = """
                {
                  "action": "synchronize",
                  "repository": { "id": 777888 },
                  "pull_request": {
                    "number": 99,
                    "title": "GTH-1 Late observed PR",
                    "html_url": "https://github.com/devpulse-org/api/pull/99",
                    "state": "open",
                    "merged": false,
                    "user": { "login": "hubot" },
                    "head": { "ref": "main", "sha": "late1" }
                  }
                }
                """;
        ingestAndProcess("deliv-pr-late-sync", "pull_request", prFirstSeenSync);

        List<IssueActivity> allActivities = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .toList();

        assertThat(allActivities.stream()
                .filter(a -> a.getActivityType() == IssueActivityType.GITHUB_PULL_REQUEST_OPENED))
                .hasSize(1);
        assertThat(allActivities.stream()
                .filter(a -> a.getActivityType() == IssueActivityType.GITHUB_PULL_REQUEST_UPDATED))
                .hasSize(3); // sync-1, edit-1, and PR #99 late-sync
        assertThat(allActivities.stream()
                .filter(a -> a.getActivityType() == IssueActivityType.GITHUB_PULL_REQUEST_MERGED))
                .hasSize(1);

        GitHubIssueReference pr42 = referenceRepository
                .findByIssueIdAndReferenceTypeAndExternalId(UUID.fromString(issueId), GitHubReferenceType.PULL_REQUEST, "42")
                .orElseThrow();
        assertThat(pr42.getState()).isEqualTo("merged");
        assertThat(pr42.getHeadSha()).isEqualTo("headsha2");
    }

    @Test
    void staleWorkerOwnershipProtectionOnLeaseExpiryCompletionAndFailure() throws Exception {
        String adminToken = registerAndGetToken("GH Admin", ADMIN_EMAIL);
        String workspaceId = createWorkspace(adminToken, "Lease WS", "gh-lease-ws");
        String projectId = createProject(adminToken, workspaceId, "Lease Proj", "LSE");
        String issueId = createIssue(adminToken, workspaceId, projectId, "Lease Issue");

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/github")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "githubRepositoryId": 555666,
                                  "ownerLogin": "devpulse-org",
                                  "repositoryName": "lease-repo",
                                  "htmlUrl": "https://github.com/devpulse-org/lease-repo"
                                }
                                """))
                .andExpect(status().isCreated());

        String payload = """
                {
                  "ref": "refs/heads/main",
                  "repository": { "id": 555666 },
                  "commits": [
                    {
                      "id": "leasesha1",
                      "message": "LSE-1 lease test",
                      "url": "https://github.com/devpulse-org/lease-repo/commit/leasesha1",
                      "author": { "username": "octocat" }
                    }
                  ]
                }
                """;
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", "lease-deliv-1")
                        .header("X-GitHub-Event", "push")
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted());

        // 1. Worker A claims delivery -> receives tokenA
        List<GitHubWebhookDelivery> claimedByA = webhookWorker.claimNextBatch("worker-A");
        assertThat(claimedByA).hasSize(1);
        GitHubWebhookDelivery claimA = claimedByA.get(0);
        UUID tokenA = claimA.getClaimToken();
        assertThat(tokenA).isNotNull();

        // 2. Lease expires and delivery is recovered
        claimA.setLockedAt(Instant.now().minusSeconds(gitHubProperties.getWorkerLockTimeoutSeconds() + 30));
        deliveryRepository.saveAndFlush(claimA);
        assertThat(webhookWorker.recoverAbandonedProcessingDeliveries()).isEqualTo(1);

        // 3. Worker B claims the same delivery -> receives tokenB != tokenA
        List<GitHubWebhookDelivery> claimedByB = webhookWorker.claimNextBatch("worker-B");
        assertThat(claimedByB).hasSize(1);
        GitHubWebhookDelivery claimB = claimedByB.get(0);
        UUID tokenB = claimB.getClaimToken();
        assertThat(tokenB).isNotNull().isNotEqualTo(tokenA);

        // 4. Stale Worker A attempts to process with tokenA -> aborted, zero business effects
        boolean staleProcessed = webhookService.processClaimedDelivery(claimA.getId(), tokenA);
        assertThat(staleProcessed).isFalse();
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(UUID.fromString(issueId))).isEmpty();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_ISSUE_REFERENCED))
                .isEmpty();

        // 5. Stale Worker A attempts to record failure with tokenA -> 0 rows updated, state preserved
        int staleFailureRows = webhookWorker.recordFailureAndScheduleRetry(
                claimA.getId(), tokenA, new RuntimeException("stale worker error")
        );
        assertThat(staleFailureRows).isZero();
        GitHubWebhookDelivery stillOwnedByB = deliveryRepository.findById(claimB.getId()).orElseThrow();
        assertThat(stillOwnedByB.getStatus()).isEqualTo(WebhookDeliveryStatus.PROCESSING);
        assertThat(stillOwnedByB.getClaimToken()).isEqualTo(tokenB);
        assertThat(stillOwnedByB.getAttempts()).isZero();
        assertThat(stillOwnedByB.getLastError()).isNull();

        // 6. Worker B processes with tokenB -> succeeds and clears ownership fields
        assertThat(webhookService.processClaimedDelivery(claimB.getId(), tokenB)).isTrue();
        GitHubWebhookDelivery completed = deliveryRepository.findById(claimB.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(WebhookDeliveryStatus.PROCESSED);
        assertThat(completed.getClaimToken()).isNull();
        assertThat(completed.getLockedAt()).isNull();
        assertThat(completed.getLockedBy()).isNull();
        assertThat(completed.getProcessedAt()).isNotNull();
        assertThat(referenceRepository.findByIssueIdOrderByCreatedAtDesc(UUID.fromString(issueId))).hasSize(1);
    }

    @Test
    void concurrentPullRequestMergeAndUpdateDeliveriesEmitExactlyOneTransition() throws Exception {
        String adminToken = registerAndGetToken("GH Admin", ADMIN_EMAIL);
        String workspaceId = createWorkspace(adminToken, "Conc PR WS", "gh-cpr-ws");
        String projectId = createProject(adminToken, workspaceId, "Conc PR Proj", "CPR");
        String issueId = createIssue(adminToken, workspaceId, projectId, "Concurrent PR Issue");

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/github")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "githubRepositoryId": 888999,
                                  "ownerLogin": "devpulse-org",
                                  "repositoryName": "conc-pr",
                                  "htmlUrl": "https://github.com/devpulse-org/conc-pr"
                                }
                                """))
                .andExpect(status().isCreated());

        // Initial PR #77 opened
        String prOpened = """
                {
                  "action": "opened",
                  "repository": { "id": 888999 },
                  "pull_request": {
                    "number": 77,
                    "title": "CPR-1 Concurrent PR",
                    "html_url": "https://github.com/devpulse-org/conc-pr/pull/77",
                    "state": "open",
                    "merged": false,
                    "user": { "login": "octocat" },
                    "head": { "ref": "feature/CPR-1", "sha": "sha0" }
                  }
                }
                """;
        ingestAndProcess("cpr-open-1", "pull_request", prOpened);

        // 1. Concurrent PR synchronize deliveries (two distinct delivery IDs)
        String prSync = """
                {
                  "action": "synchronize",
                  "repository": { "id": 888999 },
                  "pull_request": {
                    "number": 77,
                    "title": "CPR-1 Concurrent PR",
                    "html_url": "https://github.com/devpulse-org/conc-pr/pull/77",
                    "state": "open",
                    "merged": false,
                    "user": { "login": "octocat" },
                    "head": { "ref": "feature/CPR-1", "sha": "sha1" }
                  }
                }
                """;
        ingestOnly("cpr-sync-1", "pull_request", prSync);
        ingestOnly("cpr-sync-2", "pull_request", prSync);

        List<GitHubWebhookDelivery> syncClaims = webhookWorker.claimNextBatch("worker-sync");
        assertThat(syncClaims).hasSize(2);
        runConcurrently(syncClaims.get(0), syncClaims.get(1));

        List<IssueActivity> syncActivities = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .filter(a -> a.getActivityType() == IssueActivityType.GITHUB_PULL_REQUEST_UPDATED)
                .toList();
        assertThat(syncActivities).hasSize(1);

        // 2. Concurrent PR merge deliveries (two distinct delivery IDs)
        String prMerged = """
                {
                  "action": "closed",
                  "repository": { "id": 888999 },
                  "pull_request": {
                    "number": 77,
                    "title": "CPR-1 Concurrent PR",
                    "html_url": "https://github.com/devpulse-org/conc-pr/pull/77",
                    "state": "closed",
                    "merged": true,
                    "user": { "login": "octocat" },
                    "head": { "ref": "feature/CPR-1", "sha": "sha1" }
                  }
                }
                """;
        ingestOnly("cpr-merge-1", "pull_request", prMerged);
        ingestOnly("cpr-merge-2", "pull_request", prMerged);

        List<GitHubWebhookDelivery> mergeClaims = webhookWorker.claimNextBatch("worker-merge");
        assertThat(mergeClaims).hasSize(2);
        runConcurrently(mergeClaims.get(0), mergeClaims.get(1));

        List<IssueActivity> mergeActivities = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(UUID.fromString(issueId)))
                .filter(a -> a.getActivityType() == IssueActivityType.GITHUB_PULL_REQUEST_MERGED)
                .toList();
        assertThat(mergeActivities).hasSize(1);

        // Total GITHUB_ISSUE_REFERENCED outbox events for CPR-1: 1 (opened) + 1 (sync) + 1 (merged) = 3
        long refOutboxCount = outboxEventRepository
                .findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.GITHUB_ISSUE_REFERENCED)
                .stream()
                .filter(e -> e.getAggregateId().equals(UUID.fromString(issueId)))
                .count();
        assertThat(refOutboxCount).isEqualTo(3);

        GitHubIssueReference finalRef = referenceRepository
                .findByIssueIdAndReferenceTypeAndExternalId(UUID.fromString(issueId), GitHubReferenceType.PULL_REQUEST, "77")
                .orElseThrow();
        assertThat(finalRef.getState()).isEqualTo("merged");
        assertThat(finalRef.getHeadSha()).isEqualTo("sha1");
    }

    private void ingestOnly(String deliveryId, String eventType, String payload) throws Exception {
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-GitHub-Event", eventType)
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted());
    }

    private void runConcurrently(GitHubWebhookDelivery d1, GitHubWebhookDelivery d2) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return webhookService.processClaimedDelivery(d1.getId(), d1.getClaimToken());
            });
            Future<Boolean> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return webhookService.processClaimedDelivery(d2.getId(), d2.getClaimToken());
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(f1.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(f2.get(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    private void ingestAndProcess(String deliveryId, String eventType, String payload) throws Exception {
        mockMvc.perform(post("/api/v1/webhooks/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-GitHub-Delivery", deliveryId)
                        .header("X-GitHub-Event", eventType)
                        .header("X-Hub-Signature-256", sign(payload))
                        .content(payload))
                .andExpect(status().isAccepted());
        webhookWorker.processNextBatch();
    }

    private String sign(String payload) throws Exception {
        return signBytes(payload.getBytes(StandardCharsets.UTF_8));
    }

    private String signBytes(byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(gitHubProperties.getWebhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(payload);
        return "sha256=" + HexFormat.of().formatHex(digest);
    }

    private String registerAndGetToken(String fullName, String email) throws Exception {
        String body = """
                {
                  "fullName": "%s",
                  "email": "%s",
                  "password": "%s"
                }
                """.formatted(fullName, email, PASSWORD);

        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return extractJsonField(result.getResponse().getContentAsString(), "accessToken");
    }

    private String createWorkspace(String token, String name, String slug) throws Exception {
        String body = """
                {
                  "name": "%s",
                  "slug": "%s",
                  "description": "Test workspace"
                }
                """.formatted(name, slug);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private void addMember(String token, String workspaceId, String email, String role) throws Exception {
        String body = """
                {
                  "email": "%s",
                  "role": "%s"
                }
                """.formatted(email, role);

        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());
    }

    private String createProject(String token, String workspaceId, String name, String key) throws Exception {
        String body = """
                {
                  "name": "%s",
                  "projectKey": "%s",
                  "description": "Test project"
                }
                """.formatted(name, key);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private String createIssue(String token, String workspaceId, String projectId, String title) throws Exception {
        String body = """
                {
                  "title": "%s",
                  "description": "Issue description",
                  "issueType": "TASK",
                  "priority": "MEDIUM"
                }
                """.formatted(title);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return extractJsonField(result.getResponse().getContentAsString(), "id");
    }

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).as("Field %s in JSON: %s", fieldName, json).isTrue();
        return matcher.group(1);
    }
}
